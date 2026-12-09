package dev.notaejung.pebblenotes

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** 구글 Apps Script 웹 주소와 주고받는 부분 */
object Api {
    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // ----- 설정 저장 (주소·비밀번호·알림 사용 여부) -----
    private fun prefs(c: Context) = c.getSharedPreferences("config", Context.MODE_PRIVATE)
    fun url(c: Context): String = prefs(c).getString("url", "") ?: ""
    fun token(c: Context): String = prefs(c).getString("token", "") ?: ""
    fun isConfigured(c: Context) = url(c).isNotBlank() && token(c).isNotBlank()
    fun save(c: Context, url: String, token: String) {
        prefs(c).edit().putString("url", url.trim()).putString("token", token.trim()).apply()
    }
    fun notifyOn(c: Context) = prefs(c).getBoolean("notify", true)
    fun setNotify(c: Context, on: Boolean) = prefs(c).edit().putBoolean("notify", on).apply()

    /** 요청을 보내고 결과(JSON)를 돌려줌. 오류면 예외 (화면 밖 스레드에서 불러야 함) */
    fun callBlocking(c: Context, action: String, extra: JSONObject = JSONObject()): JSONObject {
        val u = url(c)
        if (u.isBlank()) throw Exception("설정에서 주소를 먼저 넣어 주세요")
        extra.put("token", token(c))
        extra.put("action", action)
        val text = post(u, extra.toString())
        val j = try {
            JSONObject(text)
        } catch (e: Exception) {
            // 로그인 화면 같은 HTML 이 오면 배포 설정(액세스 권한)이 잘못된 경우가 많음
            throw Exception("응답을 읽지 못했습니다. 웹 앱 배포의 '액세스 권한: 모든 사용자'를 확인하세요")
        }
        if (j.has("error")) throw Exception(j.optString("error"))
        return j
    }

    /** 화면에서 쓰기: 백그라운드에서 보내고 결과를 화면 스레드로 돌려줌 */
    fun call(c: Context, action: String, extra: JSONObject = JSONObject(), done: (JSONObject?, String?) -> Unit) {
        val app = c.applicationContext
        pool.execute {
            try {
                val r = callBlocking(app, action, extra)
                main.post { done(r, null) }
            } catch (e: Exception) {
                main.post { done(null, e.message ?: "알 수 없는 오류") }
            }
        }
    }

    // Apps Script 는 POST 뒤에 다른 주소(googleusercontent)로 넘겨 결과를 줌 → 넘김을 직접 따라감
    private fun post(start: String, body: String): String {
        var target = start
        var method = "POST"
        repeat(6) {
            val con = URL(target).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false
            con.connectTimeout = 20_000
            con.readTimeout = 360_000   // "지금 정리"는 최대 6분 걸릴 수 있음
            con.requestMethod = method
            if (method == "POST") {
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                con.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = con.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = con.getHeaderField("Location") ?: throw Exception("넘겨줄 주소가 없습니다 ($code)")
                target = URL(URL(target), loc).toString()
                if (code != 307 && code != 308) method = "GET"
                con.disconnect()
                return@repeat
            }
            val stream = if (code < 400) con.inputStream else con.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            con.disconnect()
            if (code >= 400) throw Exception("서버 오류 $code")
            return text
        }
        throw Exception("주소 넘김이 너무 많습니다")
    }
}
