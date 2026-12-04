package kr.sy.announcer

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** 휴대폰에서 누른 방송을 블루투스 스피커가 연결된 태블릿으로 보냄 */
object Remote {
    private fun base(host: String): String {
        val h = host.removePrefix("http://").removePrefix("https://").substringBefore('/')
        return if (h.contains(':')) "http://$h" else "http://$h:${Prefs.PORT}"
    }

    fun send(ctx: Context, kind: String, plate: String) {
        val p = Prefs(ctx)
        val label = if (kind == "done") "정비 완료 호출" else "작업장 호출"
        val head = "${Plates.pretty(plate)} $label"
        if (p.forwardHost.isBlank()) {
            Status.post("설정에서 태블릿 주소와 연결 코드를 입력하세요.", false)
            return
        }
        Status.post("$head 태블릿으로 보내는 중…", true)
        thread {
            val msg = try {
                val c = URL(base(p.forwardHost) + "/announce").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = 4000; c.readTimeout = 4000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use {
                    it.write(JSONObject().put("kind", kind).put("plate", plate).put("code", p.forwardCode)
                        .toString().toByteArray(Charsets.UTF_8))
                }
                val code = c.responseCode
                c.disconnect()
                when (code) {
                    200 -> "${java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(java.util.Date())}  $head 태블릿으로 보냄"
                    403 -> "연결 코드가 맞지 않습니다. 태블릿 앱의 4자리를 확인하세요."
                    else -> "태블릿이 방송 요청을 받지 못했습니다."
                }
            } catch (_: Exception) {
                "태블릿에 연결하지 못했습니다. 태블릿 앱이 켜져 있고 같은 와이파이인지 확인하세요."
            }
            Status.post(msg, false)
        }
    }

    /** 연결 확인 → 결과 문구 */
    fun ping(ctx: Context, done: (String) -> Unit) {
        val p = Prefs(ctx)
        thread {
            val msg = try {
                val c = URL(base(p.forwardHost) + "/ping?code=" + java.net.URLEncoder.encode(p.forwardCode, "UTF-8"))
                    .openConnection() as HttpURLConnection
                c.connectTimeout = 4000; c.readTimeout = 4000
                val o = JSONObject(c.inputStream.bufferedReader().readText())
                c.disconnect()
                if (o.optBoolean("codeOk")) "태블릿과 연결됐습니다. (앱 버전 ${o.optString("version")})"
                else "연결 코드가 맞지 않습니다."
            } catch (_: Exception) { "태블릿에 연결하지 못했습니다." }
            android.os.Handler(android.os.Looper.getMainLooper()).post { done(msg) }
        }
    }
}
