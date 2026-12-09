package dev.notaejung.pebblenotes

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject

/** 메모 한 건: 제목·주제·사람·장소, 일정/할 일 항목, 원문 */
class NoteActivity : Activity() {
    private lateinit var box: LinearLayout
    private lateinit var note: JSONObject

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        note = JSONObject(intent.getStringExtra("note") ?: "{}")
        val pad = Ui.dp(this, 14)
        box = Ui.vbox(this).apply { setPadding(pad, pad, pad, pad) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#F5F5F5")); addView(box) })
        render(null)
        loadText()
    }

    private fun render(text: String?) {
        box.removeAllViews()
        box.addView(Ui.text(this, "${Ui.fmtWhen(note.optString("when"))} · ${note.optString("kind")}", 13f, color = Ui.GRAY))
        box.addView(Ui.text(this, note.optString("title"), 20f, bold = true))
        fun tags(key: String, label: String) {
            val a = note.optJSONArray(key) ?: return
            if (a.length() > 0) box.addView(Ui.text(this, label + ": " + (0 until a.length()).joinToString(", ") { a.getString(it) }, 14f))
        }
        tags("topics", "주제"); tags("people", "사람"); tags("places", "장소")
        box.addView(Ui.button(this, "구글 드라이브에서 원본 열기") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(note.optString("url"))))
        })

        // 일정·할 일 항목
        val items = note.optJSONArray("items") ?: JSONArray()
        if (items.length() > 0) box.addView(Ui.text(this, "\n일정·할 일", 16f, bold = true))
        for (k in 0 until items.length()) {
            val it = items.getJSONObject(k)
            if (it.optString("status") == "pending") {
                box.addView(Ui.pendingCard(this, note, it, false) { reload() })
            } else {
                box.addView(Ui.card(this).apply {
                    addView(Ui.text(this@NoteActivity, it.optString("title"), 16f, bold = true))
                    addView(Ui.text(this@NoteActivity, Ui.itemLine(it) + "\n" + Ui.statusLabel(it.optString("status")), 13f, color = Ui.GRAY))
                })
            }
        }

        // 원문
        box.addView(Ui.text(this, "\n원문", 16f, bold = true))
        box.addView(Ui.card(this).apply {
            addView(Ui.text(this@NoteActivity, text ?: "불러오는 중…", 15f).apply { setTextIsSelectable(true) })
        })
    }

    private var lastText: String? = null

    private fun loadText() {
        Api.call(this, "note", JSONObject().put("id", note.optString("id"))) { r, err ->
            if (isFinishing) return@call
            lastText = if (err != null) "원문을 불러오지 못했습니다: $err" else mdToPlain(r!!.optString("text"))
            render(lastText)
        }
    }

    // 등록·무시 뒤 이 메모의 최신 상태를 다시 받아 옴
    private fun reload() {
        Api.call(this, "list") { r, err ->
            if (isFinishing || err != null) return@call
            val list = r!!.optJSONArray("list") ?: return@call
            for (i in 0 until list.length()) {
                if (list.getJSONObject(i).optString("id") == note.optString("id")) { note = list.getJSONObject(i); break }
            }
            render(lastText)
        }
    }

    // 마크다운 기호를 읽기 쉽게: "## 요약" → "【요약】", "- [ ]" → "☐"
    private fun mdToPlain(md: String) = md.lines().joinToString("\n") { line ->
        when {
            line.startsWith("# ") -> "▶ " + line.removePrefix("# ")
            line.startsWith("## ") -> "\n【" + line.removePrefix("## ").trim() + "】"
            line.startsWith("### ") -> "· " + line.removePrefix("### ")
            line.trim() == "---" -> ""
            line.trimStart().startsWith("- [ ] ") -> "☐ " + line.trimStart().removePrefix("- [ ] ")
            line.trimStart().startsWith("- [x] ") -> "☑ " + line.trimStart().removePrefix("- [x] ")
            line.trimStart().startsWith("- ") -> "• " + line.trimStart().removePrefix("- ")
            else -> line
        }.replace("**", "")
    }.trim()
}
