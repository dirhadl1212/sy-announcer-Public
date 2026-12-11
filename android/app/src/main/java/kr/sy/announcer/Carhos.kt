package kr.sy.announcer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpCookie
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * 카호스 서버에서 차량 정비 정보(고객 번호, 정비 사진)를 가져옴.
 * 휴대폰 앱에 저장한 카호스 아이디·비밀번호로 한 번 로그인하고, 그 뒤로는 받은 열쇠(토큰)를 계속 씀.
 * 비밀번호는 이 휴대폰 앱 안에만 저장되고 카호스 서버 말고는 어디로도 보내지 않음.
 */
object Carhos {
    private const val BASE = "https://carhos.com"

    class LoginError(msg: String) : Exception(msg)

    data class Photo(val url: String, val type: String)
    data class Order(val id: Long, val plate: String, val customer: String, val mobile: String?, val photos: List<Photo>)

    /** 차번호·계기판 사진은 절대 보내지 않음 */
    private val NEVER_SEND = setOf("PLATE_NUMBER", "MILEAGE")

    private fun http(
        method: String, path: String, body: String? = null, token: String? = null,
        form: Boolean = false, cookies: CookieManager? = null
    ): Pair<Int, String> {
        val url = URL(if (path.startsWith("http")) path else BASE + path)
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        c.instanceFollowRedirects = false
        c.setRequestProperty("Accept", "application/json")
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        cookies?.let { cm ->
            val list = cm.cookieStore.get(URI(BASE))
            if (list.isNotEmpty()) c.setRequestProperty("Cookie", list.joinToString("; ") { "${it.name}=${it.value}" })
        }
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", if (form) "application/x-www-form-urlencoded" else "application/json")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        cookies?.let { cm ->
            c.headerFields["Set-Cookie"]?.forEach { h ->
                try { HttpCookie.parse(h).forEach { ck -> cm.cookieStore.add(URI(BASE), ck) } } catch (_: Exception) {}
            }
        }
        val text = try {
            (if (code in 200..399) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        } catch (_: Exception) { "" }
        c.disconnect()
        return code to text
    }

    /** 아이디·비밀번호로 로그인 → 열쇠(토큰)와 정비소 번호 저장. 실패하면 LoginError */
    fun login(ctx: Context, user: String, pass: String) {
        val p = Prefs(ctx)
        var access: String? = null
        var refresh: String? = null

        // 1) 카호스 서버에 바로 로그인
        try {
            val (code, text) = http("POST", "/api/v1/auth/login",
                JSONObject().put("username", user).put("password", pass).toString())
            if (code == 200) {
                val o = JSONObject(text)
                access = o.optString("accessToken").ifBlank { null }
                refresh = o.optString("refreshToken").ifBlank { null }
            }
        } catch (_: Exception) {}

        // 2) 안 되면 카호스 웹사이트 로그인과 같은 순서로
        if (access == null) {
            val cm = CookieManager(null, CookiePolicy.ACCEPT_ALL)
            val csrf = JSONObject(http("GET", "/api/auth/csrf", cookies = cm).second).optString("csrfToken")
            if (csrf.isBlank()) throw LoginError("카호스에 연결하지 못했습니다.")
            fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
            val (code, text) = http("POST", "/api/auth/callback/credentials",
                "username=${enc(user)}&password=${enc(pass)}&csrfToken=${enc(csrf)}&callbackUrl=${enc("$BASE/repair-order")}&json=true",
                form = true, cookies = cm)
            if (code !in 200..302 || text.contains("error=")) throw LoginError("아이디 또는 비밀번호가 맞지 않습니다.")
            val s = JSONObject(http("GET", "/api/auth/session", cookies = cm).second.ifBlank { "{}" })
            access = s.optString("accessToken").ifBlank { null }
            refresh = s.optString("refreshToken").ifBlank { null }
        }
        if (access == null) throw LoginError("아이디 또는 비밀번호가 맞지 않습니다.")

        // 정비소 번호
        val (mc, mt) = http("GET", "/api/v1/auth/me", token = access)
        if (mc != 200) throw LoginError("카호스 계정 정보를 가져오지 못했습니다.")
        val ms = JSONObject(mt).optJSONArray("shopMemberships") ?: JSONArray()
        var shop = 0L
        for (i in 0 until ms.length()) {
            val id = ms.getJSONObject(i).optLong("shopId")
            if (id > 0) { shop = id; break }
        }
        if (shop == 0L) throw LoginError("이 계정에 연결된 정비소가 없습니다.")

        p.carhosUser = user
        p.carhosPass = pass
        p.carhosAccess = access
        p.carhosRefresh = refresh ?: ""
        p.carhosShop = shop
    }

    fun loggedIn(ctx: Context) = Prefs(ctx).carhosShop > 0 && Prefs(ctx).carhosUser.isNotBlank()

    /** 열쇠가 만료되면 새로 받고, 그것도 안 되면 저장된 아이디로 다시 로그인 */
    private fun authed(ctx: Context, path: String): String {
        val p = Prefs(ctx)
        if (!loggedIn(ctx)) throw LoginError("성열카 매니저 앱 설정에서 카호스 로그인을 먼저 해 주세요.")
        var (code, text) = http("GET", path, token = p.carhosAccess)
        if (code == 401 || code == 403) {
            var ok = false
            if (p.carhosRefresh.isNotBlank()) {
                val (rc, rt) = http("POST", "/api/v1/auth/refresh", JSONObject().put("refreshToken", p.carhosRefresh).toString())
                if (rc == 200) {
                    val o = JSONObject(rt)
                    val a = o.optString("accessToken")
                    if (a.isNotBlank()) {
                        p.carhosAccess = a
                        o.optString("refreshToken").takeIf { it.isNotBlank() }?.let { p.carhosRefresh = it }
                        ok = true
                    }
                }
            }
            if (!ok) login(ctx, p.carhosUser, p.carhosPass)
            val r = http("GET", path, token = p.carhosAccess)
            code = r.first; text = r.second
        }
        if (code != 200) throw LoginError("카호스에서 정보를 가져오지 못했습니다. (오류 $code)")
        return text
    }

    /** 이 차번호의 가장 최근 정비 (고객 번호 + 보낼 정비 사진) */
    fun findOrder(ctx: Context, plate: String): Order? {
        val shop = Prefs(ctx).carhosShop
        val want = Plates.normalize(plate)
        val tail = want.takeLast(5) // 지역명·앞자리 표기가 달라도 '한글+4자리'로 맞춤
        val o = JSONObject(authed(ctx, "/api/v1/shops/$shop/repair-orders?timeType=REQUEST_TIME&pageSize=100"))
        val arr = o.optJSONArray("repairOrders") ?: return null
        var best: JSONObject? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val pn = Plates.normalize(r.optString("plateNumber"))
            if (pn == want) { best = r; break }
            if (best == null && pn.takeLast(5) == tail) best = r
        }
        val r = best ?: return null
        val media = r.optJSONArray("media") ?: JSONArray()
        val photos = ArrayList<Photo>()
        for (i in 0 until media.length()) {
            val m = media.getJSONObject(i)
            val type = m.optString("imageType")
            val url = m.optString("mediaUrl")
            if (type in NEVER_SEND || url.isBlank()) continue
            if (!m.optString("contentType", "image/jpeg").startsWith("image/")) continue
            photos.add(Photo(url, type))
        }
        return Order(
            r.optLong("id"),
            r.optString("plateNumber"),
            r.optString("customerName"),
            r.optString("customerMobileNumber").filter(Char::isDigit).ifBlank { null },
            photos
        )
    }
}
