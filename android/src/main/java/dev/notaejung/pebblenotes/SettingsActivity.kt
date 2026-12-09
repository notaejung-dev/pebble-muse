package dev.notaejung.pebblenotes

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
import org.json.JSONObject

/** 설정: Apps Script 주소·비밀번호, 제미나이 키 보내기, 알림 켜기 */
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = Ui.dp(this, 16)
        val box = Ui.vbox(this).apply { setPadding(pad, pad, pad, pad) }
        setContentView(ScrollView(this).apply { addView(box) })

        // 1) 연결
        box.addView(Ui.text(this, "1. 구글 Apps Script 연결", 17f, bold = true))
        box.addView(Ui.text(this, "웹 앱 주소 (https://script.google.com/macros/s/…/exec)", 13f, color = Ui.GRAY))
        val url = EditText(this).apply { setText(Api.url(this@SettingsActivity)); inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT }
        box.addView(url)
        box.addView(Ui.text(this, "비밀번호 (setup 실행 기록에 나온 10글자)", 13f, color = Ui.GRAY))
        val token = EditText(this).apply { setText(Api.token(this@SettingsActivity)); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD }
        box.addView(token)
        val connResult = Ui.text(this, "", 14f)
        box.addView(Ui.button(this, "저장하고 연결 확인") {
            val u = url.text.toString().trim()
            if (!u.startsWith("https://") && !u.startsWith("http://10.0.2.2")) { connResult.text = "주소는 https:// 로 시작해야 합니다"; return@button }
            Api.save(this, u, token.text.toString())
            connResult.text = "확인 중…"
            Api.call(this, "status") { r, err ->
                connResult.text = if (err != null) "연결 실패: $err"
                else "연결됨 ✔ 메모 ${r!!.optInt("notes")}개 · 확인 대기 ${r.optInt("pending")}개" +
                    if (r.optBoolean("hasKey")) " · 제미나이 키 있음 (${r.optString("model")})" else " · 제미나이 키 없음"
            }
        })
        box.addView(connResult)

        // 2) 제미나이 키 (주제·일정 뽑기에 사용, 구글 쪽에만 저장)
        box.addView(Ui.text(this, "\n2. 제미나이 키 보내기", 17f, bold = true))
        box.addView(Ui.text(this, "Memory and Trans 에서 쓰는 Gemini API 키. 폰에는 저장하지 않고 구글 Apps Script 쪽에만 저장됩니다. 이미 보냈으면 비워 두세요.", 13f, color = Ui.GRAY))
        val key = EditText(this).apply { hint = "AIza…"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        box.addView(key)
        box.addView(Ui.text(this, "모델 (비우면 gemini-3.5-flash)", 13f, color = Ui.GRAY))
        val model = EditText(this).apply { hint = "gemini-3.5-flash" }
        box.addView(model)
        val keyResult = Ui.text(this, "", 14f)
        box.addView(Ui.button(this, "키 보내고 시험하기") {
            keyResult.text = "보내는 중…"
            val req = JSONObject().put("key", key.text.toString().trim())
            model.text.toString().trim().takeIf { it.isNotEmpty() }?.let { req.put("model", it) }
            Api.call(this, "setKey", req) { r, err ->
                keyResult.text = when {
                    err != null -> "실패: $err"
                    r!!.optBoolean("ok") -> { key.setText(""); "제미나이 연결됨 ✔ (다음 정리부터 분석)" }
                    else -> "키는 저장했지만 시험 실패: " + r.optString("error")
                }
            }
        })
        box.addView(keyResult)

        // 3) 알림
        box.addView(Ui.text(this, "\n3. 알림", 17f, bold = true))
        box.addView(CheckBox(this).apply {
            text = "확인할 일정·할 일이 새로 생기면 알림 (1시간마다 확인)"
            isChecked = Api.notifyOn(this@SettingsActivity)
            setOnCheckedChangeListener { _, on ->
                Api.setNotify(this@SettingsActivity, on)
                CheckWorker.schedule(this@SettingsActivity)
            }
        })
    }
}
