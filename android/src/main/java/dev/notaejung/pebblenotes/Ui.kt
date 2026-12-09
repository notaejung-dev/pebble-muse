package dev.notaejung.pebblenotes

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Calendar

/** 화면 조각을 코드로 만드는 작은 도구들 */
object Ui {
    val ORANGE = Color.parseColor("#FF7A00")
    val GRAY = Color.parseColor("#666666")
    private val WEEK = arrayOf("일", "월", "화", "수", "목", "금", "토")

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun text(c: Context, s: String, size: Float = 15f, bold: Boolean = false, color: Int = Color.BLACK) =
        TextView(c).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(c, 2), 0, dp(c, 2))
        }

    fun button(c: Context, s: String, onClick: () -> Unit) = Button(c).apply {
        text = s
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    fun vbox(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    /** 버튼들을 한 줄에 같은 너비로 */
    fun row(c: Context, vararg views: View) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    /** 둥근 테두리 카드 */
    fun card(c: Context) = vbox(c).apply {
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            setStroke(dp(c, 1), Color.parseColor("#DDDDDD"))
            cornerRadius = dp(c, 10).toFloat()
        }
        setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(c, 6), 0, dp(c, 6)) }
    }

    fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

    /** "2026-12-09 23:57" → "12/9 (수) 23:57" */
    fun fmtWhen(w: String): String {
        if (w.length < 16) return w
        val cal = Calendar.getInstance().apply { set(w.substring(0, 4).toInt(), w.substring(5, 7).toInt() - 1, w.substring(8, 10).toInt()) }
        return "${w.substring(5, 7).toInt()}/${w.substring(8, 10).toInt()} (${WEEK[cal.get(Calendar.DAY_OF_WEEK) - 1]}) ${w.substring(11, 16)}"
    }

    /** 항목 한 줄 설명: "일정 · 2026-12-10 06:30 · 장소" */
    fun itemLine(it: JSONObject): String {
        val parts = mutableListOf(if (it.optString("kind") == "event") "일정" else "할 일")
        val d = it.optString("date")
        if (d.isNotEmpty()) parts.add(d + (it.optString("time").let { t -> if (t.isNotEmpty()) " $t" else "" }))
        it.optString("location").takeIf { s -> s.isNotEmpty() }?.let { s -> parts.add(s) }
        return parts.joinToString(" · ")
    }

    fun statusLabel(s: String) = when (s) {
        "event" -> "캘린더 일정으로 등록함"
        "task" -> "할 일로 등록함"
        "ignored" -> "무시함"
        else -> "확인 대기"
    }

    /**
     * 등록 확인 창: 제목·날짜·시간·길이·장소를 고친 뒤 등록
     * choice = "event"(구글 캘린더 일정) / "task"(구글 할 일)
     */
    fun decideDialog(a: Activity, note: JSONObject, item: JSONObject, choice: String, done: () -> Unit) {
        val box = vbox(a).apply { setPadding(dp(a, 20), dp(a, 8), dp(a, 20), 0) }
        fun field(label: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
            box.addView(text(a, label, 13f, color = GRAY))
            val e = EditText(a).apply { setText(value); inputType = type }
            box.addView(e)
            return e
        }
        val title = field("제목", item.optString("title"))
        val date = field("날짜 (누르면 달력, 비우면 날짜 없음)", item.optString("date"))
        val time = field("시간 (누르면 시계, 비우면 종일)", item.optString("time"))
        // 날짜·시간은 직접 치지 않고 고르게 함 (길게 누르면 지움)
        date.isFocusable = false
        time.isFocusable = false
        date.setOnClickListener {
            val cal = Calendar.getInstance()
            val cur = date.text.toString()
            if (cur.length == 10) cal.set(cur.substring(0, 4).toInt(), cur.substring(5, 7).toInt() - 1, cur.substring(8, 10).toInt())
            DatePickerDialog(a, { _, y, m, d -> date.setText("%04d-%02d-%02d".format(y, m + 1, d)) },
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
        }
        time.setOnClickListener {
            val cur = time.text.toString()
            val h = if (cur.length == 5) cur.substring(0, 2).toInt() else 9
            val m = if (cur.length == 5) cur.substring(3, 5).toInt() else 0
            TimePickerDialog(a, { _, hh, mm -> time.setText("%02d:%02d".format(hh, mm)) }, h, m, true).show()
        }
        date.setOnLongClickListener { date.setText(""); true }
        time.setOnLongClickListener { time.setText(""); true }
        box.addView(text(a, "날짜·시간 칸을 길게 누르면 지워집니다", 12f, color = GRAY))
        val minutes = if (choice == "event") field("길이 (분)", item.optInt("minutes", 60).toString(), InputType.TYPE_CLASS_NUMBER) else null
        val place = field("장소", item.optString("location"))

        AlertDialog.Builder(a)
            .setTitle(if (choice == "event") "구글 캘린더 일정으로 등록" else "구글 할 일로 등록")
            .setView(box)
            .setPositiveButton("등록") { _, _ ->
                val req = JSONObject()
                    .put("noteId", note.optString("id"))
                    .put("itemId", item.optString("id"))
                    .put("choice", choice)
                    .put("title", title.text.toString())
                    .put("date", date.text.toString())
                    .put("time", time.text.toString())
                    .put("location", place.text.toString())
                minutes?.let { req.put("minutes", it.text.toString().toIntOrNull() ?: 60) }
                send(a, req, if (choice == "event") "캘린더에 등록했습니다" else "할 일로 등록했습니다", done)
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 무시 (확인 후) */
    fun ignoreDialog(a: Activity, note: JSONObject, item: JSONObject, done: () -> Unit) {
        AlertDialog.Builder(a)
            .setMessage("\"${item.optString("title")}\"\n캘린더에 넣지 않고 무시할까요?")
            .setPositiveButton("무시") { _, _ ->
                val req = JSONObject().put("noteId", note.optString("id")).put("itemId", item.optString("id")).put("choice", "ignore")
                send(a, req, "무시했습니다", done)
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun send(a: Activity, req: JSONObject, okMsg: String, done: () -> Unit) {
        Api.call(a, "decide", req) { _, err ->
            if (a.isFinishing) return@call
            toast(a, err ?: okMsg)
            done()
        }
    }

    /** 확인 대기 항목 카드 (메인 화면·메모 화면 공통) */
    fun pendingCard(a: Activity, note: JSONObject, item: JSONObject, showNote: Boolean, done: () -> Unit): View {
        val c = card(a)
        if (showNote) c.addView(text(a, "${fmtWhen(note.optString("when"))} ${note.optString("kind")} · ${note.optString("title")}", 12f, color = GRAY))
        c.addView(text(a, item.optString("title"), 17f, bold = true))
        c.addView(text(a, "제안: " + itemLine(item), 13f, color = ORANGE))
        c.addView(row(a,
            button(a, "일정으로") { decideDialog(a, note, item, "event", done) },
            button(a, "할 일로") { decideDialog(a, note, item, "task", done) },
            button(a, "무시") { ignoreDialog(a, note, item, done) }))
        return c
    }

    fun center(v: TextView) = v.apply { gravity = Gravity.CENTER }
}
