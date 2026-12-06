package dev.notaejung.musehelper

import android.content.Context
import android.util.Log
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * 시계 Muse 앱으로 보내는 쪽.
 * 시계 앱(watch/src/c/main.c)과 같은 약속(키 번호·상태 번호)을 씀.
 */
object WatchBridge {
    val APP_UUID: UUID = UUID.fromString("d7a8973c-240f-4ca0-87b3-45de4849ecff")

    // 키 번호 (watch/package.json 의 messageKeys 와 같음)
    private const val K_TEXT = 2u
    private const val K_STATUS = 3u
    private const val K_IDX = 4u
    private const val K_TOTAL = 5u
    private const val K_FROMME = 6u
    private const val K_HIST = 7u
    private const val K_ERRMSG = 8u

    // 상태 번호
    private const val ST_CHUNK = 0
    const val ST_SENT = 1
    const val ST_ERROR = 2
    const val ST_INFO = 3
    private const val ST_HIST_BEGIN = 4

    private const val CHUNK_BYTES = 700     // 한 번에 보내는 글 크기 (시계 받는 칸 2048바이트보다 작게)
    private const val MAX_MSG_BYTES = 1400  // 시계에 보내는 한 메시지 최대 크기
    private const val HISTORY_COUNT = 6     // 시계를 열 때 보내 줄 최근 대화 수

    @Volatile var watchAppOpen = false      // 시계에서 Muse 앱이 열려 있는지

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()              // 메시지가 섞이지 않게 하나씩 차례로 보냄
    private var sender: DefaultPebbleSender? = null

    private fun sender(ctx: Context): DefaultPebbleSender =
        sender ?: DefaultPebbleSender(ctx.applicationContext).also { sender = it }

    // 시계로 사전(키→값) 하나 보내기
    private suspend fun push(ctx: Context, data: Map<UInt, PebbleDictionaryItem>) {
        val result = sender(ctx).sendDataToPebble(APP_UUID, data)
        Log.i("MuseHelper", "watch send ${data[K_STATUS]} -> $result")
    }

    // 상태 알림 (보냄·오류·안내)
    fun sendStatus(ctx: Context, status: Int, message: String = "") {
        scope.launch {
            lock.withLock {
                push(ctx, mapOf(
                    K_STATUS to PebbleDictionaryItem.UInt8(status.toUByte()),
                    K_ERRMSG to PebbleDictionaryItem.Text(message.take(70)),
                ))
            }
        }
    }

    // 메시지 하나를 조각내어 보내기
    private suspend fun pushMessage(ctx: Context, text: String, fromMe: Boolean, hist: Boolean) {
        val parts = splitUtf8(trimUtf8(text, MAX_MSG_BYTES), CHUNK_BYTES)
        parts.forEachIndexed { i, part ->
            push(ctx, mapOf(
                K_STATUS to PebbleDictionaryItem.UInt8(ST_CHUNK.toUByte()),
                K_IDX to PebbleDictionaryItem.UInt8(i.toUByte()),
                K_TOTAL to PebbleDictionaryItem.UInt8(parts.size.toUByte()),
                K_FROMME to PebbleDictionaryItem.UInt8(if (fromMe) 1u else 0u),
                K_HIST to PebbleDictionaryItem.UInt8(if (hist) 1u else 0u),
                K_TEXT to PebbleDictionaryItem.Text(part),
            ))
        }
    }

    // 새 Muse 답을 시계로 (시계 앱이 열려 있을 때만)
    fun sendMuseReply(ctx: Context, text: String) {
        if (!watchAppOpen) return
        scope.launch { lock.withLock { pushMessage(ctx, text, fromMe = false, hist = false) } }
    }

    // 시계 앱을 열었을 때: 최근 대화 + 준비 상태
    fun sendHistory(ctx: Context) {
        scope.launch {
            lock.withLock {
                push(ctx, mapOf(K_STATUS to PebbleDictionaryItem.UInt8(ST_HIST_BEGIN.toUByte())))
                ReplyStore.readLog(ctx).takeLast(HISTORY_COUNT).forEach {
                    pushMessage(ctx, it.text, it.fromMe, hist = true)
                }
                val info = if (ReplyStore.replyTarget != null) "준비됨"
                           else "Muse 알림을 한 번 받아야 해요"
                push(ctx, mapOf(
                    K_STATUS to PebbleDictionaryItem.UInt8(ST_INFO.toUByte()),
                    K_ERRMSG to PebbleDictionaryItem.Text(info),
                ))
            }
        }
    }

    // UTF-8 바이트 기준으로 자르기 (한글이 중간에 깨지지 않게 글자 단위로)
    private fun trimUtf8(s: String, maxBytes: Int): String {
        if (s.toByteArray(Charsets.UTF_8).size <= maxBytes) return s
        val sb = StringBuilder()
        var used = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            val b = ch.toByteArray(Charsets.UTF_8).size
            if (used + b > maxBytes - 3) break   // "…" 자리(3바이트) 남김
            sb.append(ch); used += b; i += Character.charCount(cp)
        }
        return sb.append("…").toString()
    }

    private fun splitUtf8(s: String, maxBytes: Int): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var used = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            val b = ch.toByteArray(Charsets.UTF_8).size
            if (used + b > maxBytes) { out.add(sb.toString()); sb.clear(); used = 0 }
            sb.append(ch); used += b; i += Character.charCount(cp)
        }
        if (sb.isNotEmpty() || out.isEmpty()) out.add(sb.toString())
        return out
    }
}
