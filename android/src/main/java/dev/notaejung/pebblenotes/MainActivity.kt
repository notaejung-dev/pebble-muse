package dev.notaejung.pebblenotes

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 첫 화면: 위쪽 상태·버튼, 아래 "확인 대기" 또는 "메모 목록" */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var content: LinearLayout
    private lateinit var tabPending: Button
    private lateinit var tabNotes: Button
    private var showPending = true
    private var data: JSONObject? = null
    private var askedSettings = false   // 설정 화면은 처음 한 번만 자동으로 띄움

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = Ui.dp(this, 14)
        val root = Ui.vbox(this).apply { setPadding(pad, pad, pad, 0); setBackgroundColor(Color.parseColor("#F5F5F5")) }

        status = Ui.text(this, "불러오는 중…", 13f, color = Ui.GRAY)
        root.addView(status)
        root.addView(Ui.row(this,
            Ui.button(this, "지금 정리") { runNow() },
            Ui.button(this, "목차 열기") { openUrl(data?.optString("indexUrl")) },
            Ui.button(this, "설정") { startActivity(Intent(this, SettingsActivity::class.java)) }))
        tabPending = Ui.button(this, "확인 대기") { showPending = true; render() }
        tabNotes = Ui.button(this, "메모 목록") { showPending = false; render() }
        root.addView(Ui.row(this, tabPending, tabNotes))

        content = Ui.vbox(this)
        val scroll = ScrollView(this).apply { addView(content) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        // 알림 허락 (안드로이드 13 이상) + 1시간마다 확인 예약
        if (Build.VERSION.SDK_INT >= 33 && Api.notifyOn(this) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        CheckWorker.schedule(this)
        if (intent?.getBooleanExtra("pending", false) == true) showPending = true
    }

    override fun onResume() {
        super.onResume()
        if (!Api.isConfigured(this)) {
            status.text = "설정에서 주소와 비밀번호를 넣어 주세요"
            content.removeAllViews()
            if (!askedSettings) {
                askedSettings = true
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        load()
    }

    // 목록 불러오기
    private fun load() {
        status.text = "불러오는 중…"
        Api.call(this, "list") { r, err ->
            if (err != null) { status.text = "연결 실패: $err"; return@call }
            data = r
            CheckWorker.remember(this, r!!.optInt("pending"))
            render()
        }
    }

    // "지금 정리": 새 메모 분석 (몇 분 걸릴 수 있음)
    private fun runNow() {
        status.text = "정리하는 중… (새 메모가 많으면 몇 분 걸려요)"
        Api.call(this, "run") { r, err ->
            if (err != null) { status.text = "정리 실패: $err"; return@call }
            val more = r!!.optInt("remaining")
            Ui.toast(this, "새로 정리한 메모 ${r.optInt("analyzed")}개" + if (more > 0) " (남은 $more 개는 다음에)" else "")
            load()
        }
    }

    private fun render() {
        val d = data ?: return
        val list = d.optJSONArray("list") ?: JSONArray()
        val pending = d.optInt("pending")
        val last = d.optLong("lastRun")
        val lastTxt = if (last > 0) SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(last)) else "아직 없음"
        var st = "메모 ${d.optInt("notes")}개 · 확인 대기 ${pending}개 · 마지막 정리 $lastTxt"
        if (!d.optBoolean("hasKey")) st += "\n제미나이 키가 없어 기본 정리만 합니다 (설정에서 보내기)"
        else if (d.optInt("needAi") > 0) st += "\n제미나이 분석 대기 ${d.optInt("needAi")}개 (다음 정리 때 다시 시도)"
        if (d.optString("lastError").isNotEmpty()) st += "\n최근 오류: " + d.optString("lastError")
        status.text = st
        tabPending.text = "확인 대기 ($pending)"
        tabNotes.text = "메모 목록 (${list.length()})"
        tabPending.alpha = if (showPending) 1f else 0.55f
        tabNotes.alpha = if (showPending) 0.55f else 1f

        content.removeAllViews()
        if (showPending) {
            var n = 0
            for (i in 0 until list.length()) {
                val note = list.getJSONObject(i)
                val items = note.optJSONArray("items") ?: continue
                for (k in 0 until items.length()) {
                    val it = items.getJSONObject(k)
                    if (it.optString("status") != "pending") continue
                    content.addView(Ui.pendingCard(this, note, it, true) { load() })
                    n++
                }
            }
            if (n == 0) content.addView(Ui.center(Ui.text(this, "\n확인할 일정·할 일이 없습니다", 15f, color = Ui.GRAY)))
        } else {
            for (i in 0 until list.length()) content.addView(noteCard(list.getJSONObject(i)))
            if (list.length() == 0) content.addView(Ui.center(Ui.text(this, "\n정리된 메모가 없습니다", 15f, color = Ui.GRAY)))
        }
    }

    // 메모 목록의 카드 한 장
    private fun noteCard(note: JSONObject) = Ui.card(this).apply {
        addView(Ui.text(this@MainActivity, "${Ui.fmtWhen(note.optString("when"))} · ${note.optString("kind")}", 12f, color = Ui.GRAY))
        addView(Ui.text(this@MainActivity, note.optString("title"), 17f, bold = true))
        note.optString("summary").takeIf { it.isNotEmpty() }?.let {
            addView(Ui.text(this@MainActivity, it, 14f).apply { maxLines = 3 })
        }
        val tags = note.optJSONArray("topics")
        if (tags != null && tags.length() > 0) {
            addView(Ui.text(this@MainActivity, (0 until tags.length()).joinToString(" ") { "#" + tags.getString(it) }, 13f, color = Ui.ORANGE))
        }
        val items = note.optJSONArray("items") ?: JSONArray()
        var p = 0; var reg = 0
        for (k in 0 until items.length()) when (items.getJSONObject(k).optString("status")) {
            "pending" -> p++
            "event", "task" -> reg++
        }
        if (p + reg > 0) addView(Ui.text(this@MainActivity, "확인 대기 $p · 등록함 $reg", 12f, color = Ui.GRAY))
        setOnClickListener {
            startActivity(Intent(this@MainActivity, NoteActivity::class.java).putExtra("note", note.toString()))
        }
    }

    private fun openUrl(u: String?) {
        if (u.isNullOrEmpty()) { Ui.toast(this, "아직 목차 문서가 없습니다"); return }
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
    }
}
