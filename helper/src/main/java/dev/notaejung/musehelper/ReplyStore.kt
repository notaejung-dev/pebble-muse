package dev.notaejung.musehelper

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * 앱 전체가 함께 쓰는 저장소.
 * - Muse로 지정한 앱 이름(패키지)
 * - 가장 최근 Muse 알림의 '답장' 통로 (메모리에만 보관: 안드로이드가 파일로 저장하는 걸 허락하지 않음)
 * - 답장 버튼이 있는 알림을 보낸 앱 목록 (Muse 앱을 고르기 위한 후보)
 * - 대화 기록 (최근 50개, 파일에 저장)
 */
object ReplyStore {

    // 답장 통로 한 개: 알림의 답장 버튼이 가진 정보
    class ReplyTarget(
        val pendingIntent: PendingIntent,      // 답장을 Muse 앱으로 보내는 통로
        val remoteInputs: Array<RemoteInput>,  // 답장 글을 넣을 칸 정보
        val receivedAt: Long,                  // 이 알림을 받은 시각
        var notificationRemoved: Boolean = false // 폰 알림창에서 지워졌는지
    )

    // 대화 기록 한 줄
    data class LogLine(val time: Long, val fromMe: Boolean, val text: String)

    private const val PREFS = "muse_helper"
    private const val KEY_TARGET = "target_package"
    private const val KEY_LOG = "log"
    private const val MAX_LOG = 50

    @Volatile var replyTarget: ReplyTarget? = null
    val candidates = linkedMapOf<String, String>()   // 패키지 → 앱 이름
    @Volatile var listenerConnected = false          // 알림 읽기 서비스가 연결돼 있는지

    // 화면이 바뀐 내용을 다시 그리도록 알려 줄 대상들
    private val watchers = mutableListOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addWatcher(w: () -> Unit) { watchers.add(w) }
    fun removeWatcher(w: () -> Unit) { watchers.remove(w) }
    fun changed() { main.post { watchers.toList().forEach { it() } } }

    // ---- Muse로 지정한 앱 ----
    fun targetPackage(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TARGET, null)

    fun setTargetPackage(ctx: Context, pkg: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TARGET, pkg).apply()
        replyTarget = null   // 다른 앱으로 바꾸면 이전 통로는 버림
        changed()
    }

    // ---- 대화 기록 ----
    fun readLog(ctx: Context): List<LogLine> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LOG, "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            LogLine(o.getLong("t"), o.getBoolean("me"), o.getString("x"))
        }
    }

    // 기록에 추가. 같은 Muse 글이 연달아 오면 추가하지 않고 false
    fun addLog(ctx: Context, fromMe: Boolean, text: String): Boolean {
        val list = readLog(ctx).toMutableList()
        // 같은 알림이 다시 올라오는 경우(업데이트) 같은 글이 연달아 쌓이지 않게
        val last = list.lastOrNull()
        if (!fromMe && last != null && !last.fromMe && last.text == text) return false
        list.add(LogLine(System.currentTimeMillis(), fromMe, text))
        val arr = JSONArray()
        list.takeLast(MAX_LOG).forEach {
            arr.put(JSONObject().put("t", it.time).put("me", it.fromMe).put("x", it.text))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LOG, arr.toString()).apply()
        changed()
        return true
    }

    // 보내기 결과: 성공 여부 + 사람이 읽을 문장 (시계에는 짧은 문장을 씀)
    data class SendResult(val ok: Boolean, val message: String, val short: String)

    /**
     * 기억해 둔 답장 통로로 글을 보냄.
     */
    fun send(ctx: Context, text: String): SendResult {
        val target = replyTarget ?: return SendResult(
            false, "답장 통로가 없어요. Muse에게서 알림을 한 번 받아야 해요.", "Muse 알림을 한 번 받아야 해요"
        )
        return try {
            // 답장 칸마다 같은 글을 넣어 Muse 앱이 알림에서 답장한 것처럼 받게 함
            val results = Bundle()
            target.remoteInputs.forEach { results.putCharSequence(it.resultKey, text) }
            val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            RemoteInput.addResultsToIntent(target.remoteInputs, fill, results)
            target.pendingIntent.send(ctx, 0, fill)
            addLog(ctx, true, text)
            SendResult(
                true,
                if (target.notificationRemoved) "보냈어요 (알림이 지워진 뒤의 통로로 보냄)" else "보냈어요",
                "보냄"
            )
        } catch (e: PendingIntent.CanceledException) {
            replyTarget = null
            changed()
            SendResult(false, "통로가 끊겼어요. Muse 알림을 한 번 더 받아야 해요.", "통로 끊김: Muse 알림 필요")
        } catch (e: Exception) {
            SendResult(false, "보내기 실패: ${e.javaClass.simpleName} ${e.message ?: ""}", "보내기 실패")
        }
    }
}
