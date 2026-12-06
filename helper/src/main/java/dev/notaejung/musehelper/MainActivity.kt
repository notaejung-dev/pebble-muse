package dev.notaejung.musehelper

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 첫 화면 (1단계 실험용).
 * 1) 알림 접근 권한 켜기  2) Muse 앱 지정  3) 답장 통로 상태  4) 시험 보내기  5) 대화 기록
 */
class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private lateinit var input: EditText
    private lateinit var resultView: TextView
    private val redraw: () -> Unit = { render() }
    private var lastResult = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        setContentView(ScrollView(this).apply { addView(root) })
        input = EditText(this).apply { hint = "Muse에게 보낼 말"; minLines = 2 }
        resultView = TextView(this)
        render()
        handleAutoSend(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAutoSend(intent)
    }

    override fun onResume() {
        super.onResume()
        ReplyStore.addWatcher(redraw)
        render()
    }

    override fun onPause() {
        ReplyStore.removeWatcher(redraw)
        super.onPause()
    }

    // 자동 시험용(시험판에서만): 빌드 컴퓨터가 "auto_send" 글을 넘기면 바로 보내 봄
    private fun handleAutoSend(i: Intent?) {
        if (!BuildConfig.DEBUG) return
        val text = i?.getStringExtra("auto_send") ?: return
        lastResult = ReplyStore.send(this, text).message
        render()
    }

    // 알림 접근 권한이 켜져 있는지
    private fun hasListenerAccess(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, MuseListener::class.java)
        return flat.split(":").any { ComponentName.unflattenFromString(it) == me }
    }

    // 화면 전체를 현재 상태로 다시 그림
    private fun render() {
        val keepText = input.text.toString()
        root.removeAllViews()

        title("Muse 도우미 (1단계 실험)")

        // 1) 알림 접근 권한
        section("1. 알림 접근 권한")
        if (hasListenerAccess()) {
            line(if (ReplyStore.listenerConnected) "켜짐 · 알림 읽는 중" else "켜짐 · 연결 기다리는 중", ok = true)
        } else {
            line("꺼짐 — 아래 버튼을 눌러 'Muse 도우미'를 허용해 주세요", ok = false)
            button("알림 접근 설정 열기") {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        // 2) Muse 앱 지정
        section("2. Muse 앱")
        val target = ReplyStore.targetPackage(this)
        line(if (target != null) "지정됨: ${ReplyStore.candidates[target] ?: target}\n($target)" else "아직 안 정함 — Muse에게서 알림을 한 번 받으면 아래에 나타나요", ok = target != null)
        ReplyStore.candidates.filterKeys { it != target }.forEach { (pkg, label) ->
            button("'$label'을(를) Muse로 지정") { ReplyStore.setTargetPackage(this, pkg) }
        }

        // 3) 답장 통로 상태
        section("3. 답장 통로")
        val t = ReplyStore.replyTarget
        if (t == null) {
            line("없음 — Muse 알림을 한 번 받아야 생겨요\n(폰을 껐다 켜거나 이 앱이 종료되면 다시 받아야 해요)", ok = false)
        } else {
            val whenStr = DateFormat.format("M/d HH:mm", t.receivedAt)
            line("있음 — $whenStr 에 받은 알림" + if (t.notificationRemoved) "\n(알림창에서는 지워짐 · 통로는 기억 중)" else "", ok = true)
        }

        // 4) 시험 보내기
        section("4. 시험 보내기")
        input.setText(keepText)
        (input.parent as? LinearLayout)?.removeView(input)
        root.addView(input)
        button("Muse에게 보내기") {
            val text = input.text.toString().trim()
            if (text.isEmpty()) return@button
            lastResult = ReplyStore.send(this, text).message
            input.setText("")
            render()
        }
        if (lastResult.isNotEmpty()) {
            (resultView.parent as? LinearLayout)?.removeView(resultView)
            resultView.text = lastResult
            resultView.setTextColor(Color.rgb(30, 90, 160))
            root.addView(resultView)
        }

        // 5) 대화 기록 (최신이 위)
        section("5. 대화 기록")
        val log = ReplyStore.readLog(this)
        if (log.isEmpty()) line("아직 없음", ok = null)
        log.reversed().forEach {
            val who = if (it.fromMe) "나" else "Muse"
            line("[$who ${DateFormat.format("M/d HH:mm", it.time)}] ${it.text}", ok = null)
        }
    }

    // ---- 화면 조각 만드는 도우미들 ----
    private fun title(s: String) = root.addView(TextView(this).apply {
        text = s; textSize = 22f; setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, 0, dp(8))
    })

    private fun section(s: String) = root.addView(TextView(this).apply {
        text = s; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(18), 0, dp(4))
    })

    private fun line(s: String, ok: Boolean?) = root.addView(TextView(this).apply {
        text = s; textSize = 15f
        setTextColor(when (ok) { true -> Color.rgb(20, 120, 50); false -> Color.rgb(190, 60, 40); null -> Color.DKGRAY })
        setPadding(0, dp(2), 0, dp(2))
    })

    private fun button(s: String, onClick: () -> Unit) = root.addView(Button(this).apply {
        text = s; gravity = Gravity.CENTER; setOnClickListener(View.OnClickListener { onClick() })
    })

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
