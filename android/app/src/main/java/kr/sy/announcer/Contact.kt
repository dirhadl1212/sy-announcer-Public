package kr.sy.announcer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 고객 전화 걸기 / 완료 문자 보내기. 전화·문자는 항상 사장님 휴대폰에서 나감.
 *
 *  - 휴대폰에서 누르면: '전화 도우미' 앱이 바로 전화를 걸고 / 완료 문자를 바로 보냄
 *    (도우미가 없으면 번호가 입력된 전화 화면 / 문구가 채워진 문자 화면)
 *  - 태블릿·PC에서 누르면: 태블릿이 요청을 보관 → 휴대폰이 태블릿에 계속 물어보다가 받아 감 → 바로 전화
 *
 * 삼성 보안이 '접근성 + 직접 전화 발신'이 한 앱에 같이 있으면 보이스피싱 앱으로 보고 설치를 막기 때문에
 * 직접 발신은 접근성이 없는 작은 '전화 도우미' 앱이 맡는다.
 */
object Contact {
    private const val CH = "call"
    const val HELPER_PKG = "kr.sy.announcer.caller"
    private const val HELPER_ACTION = "kr.sy.announcer.caller.CALL"
    private const val HELPER_SMS = "kr.sy.announcer.caller.SMS"
    private val recentSms = HashMap<String, Long>()

    /** 이 기기가 전화를 걸 수 있는 휴대폰인지 */
    fun isPhone(ctx: Context) = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun helperInstalled(ctx: Context) = try {
        ctx.packageManager.getPackageInfo(HELPER_PKG, 0); true
    } catch (_: Exception) { false }

    /** 도우미가 안내방송 앱보다 옛 버전인지 (둘은 항상 같은 번호로 함께 빌드됨) */
    @Suppress("DEPRECATION")
    fun helperOutdated(ctx: Context): Boolean = try {
        val pm = ctx.packageManager
        val h = pm.getPackageInfo(HELPER_PKG, 0)
        val me = pm.getPackageInfo(ctx.packageName, 0)
        val hc = if (android.os.Build.VERSION.SDK_INT >= 28) h.longVersionCode else h.versionCode.toLong()
        val mc = if (android.os.Build.VERSION.SDK_INT >= 28) me.longVersionCode else me.versionCode.toLong()
        hc < mc
    } catch (_: Exception) { false }

    private fun dialIntent(phone: String): Intent =
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun smsIntent(phone: String, text: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone"))
            .putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // ───────── 누른 쪽 ─────────

    /** 플로팅 창에서 '전화'를 누름 */
    /** 이 기기에서 직접 전화·문자를 낼지: 담당 휴대폰이거나, 연결된 휴대폰 없이 혼자 쓰는 휴대폰 */
    private fun dialsHere(ctx: Context) = isPhone(ctx) && (Prefs(ctx).forward || !phoneOnline())

    fun call(ctx: Context, plate: String?, phone: String) {
        if (dialsHere(ctx)) { callHere(ctx, plate, phone, pressedHere = true); return }
        send(ctx, "call", plate, phone)
    }

    /** '완료 문자'를 누름 */
    fun sms(ctx: Context, plate: String, phone: String) {
        if (dialsHere(ctx)) { openSms(ctx, plate, phone, pressedHere = true); return }
        send(ctx, "sms", plate, phone)
    }

    /** 태블릿이면 보관함에 넣고, 태블릿으로 보내는 기기면 태블릿에 보냄 */
    private fun send(ctx: Context, action: String, plate: String?, phone: String) {
        val p = Prefs(ctx)
        if (p.forward && p.forwardHost.isNotBlank() && !isSelf(p.forwardHost)) {
            post(p.forwardHost, "/$action", JSONObject().put("code", p.forwardCode).put("plate", plate ?: "").put("phone", phone)) { status ->
                Status.post(result(action, status), false)
            }
        } else {
            Status.post(result(action, handle(ctx, action, plate, phone)), false)
        }
    }

    private fun result(action: String, status: Int) = when (status) {
        200 -> if (action == "call") "휴대폰에서 전화를 겁니다." else "휴대폰에서 완료 문자를 보냅니다."
        403 -> "연결 코드가 맞지 않습니다."
        409 -> "휴대폰이 연결되어 있지 않습니다. 휴대폰 앱이 켜져 있고 같은 와이파이인지 확인하세요."
        else -> "태블릿에 연결하지 못했습니다."
    }

    // ───────── 태블릿: 휴대폰에 넘길 요청 보관함 ─────────

    private val inbox = LinkedBlockingQueue<JSONObject>()
    @Volatile var phoneSeen = 0L

    fun phoneOnline() = System.currentTimeMillis() - phoneSeen < 70_000L

    /** /call, /sms 요청 처리 (PC·휴대폰·태블릿 화면에서 온 것). 반환: HTTP 상태 코드 */
    fun handle(ctx: Context, action: String, plate: String?, phone: String): Int {
        // 담당 휴대폰이 연결돼 있으면 항상 그쪽으로 (LTE 태블릿이어도 태블릿에서 걸지 않음)
        if (!Prefs(ctx).forward && phoneOnline()) {
            inbox.offer(JSONObject().put("action", action).put("plate", plate ?: "").put("phone", phone)
                .put("at", System.currentTimeMillis()))
            return 200
        }
        if (isPhone(ctx)) {
            if (action == "call") callHere(ctx, plate, phone, pressedHere = false)
            else openSms(ctx, plate ?: "", phone, pressedHere = false)
            return 200
        }
        if (!phoneOnline()) return 409
        inbox.offer(JSONObject().put("action", action).put("plate", plate ?: "").put("phone", phone)
            .put("at", System.currentTimeMillis()))
        return 200
    }

    /** 휴대폰이 /inbox로 물어보면 최대 25초 기다렸다가 요청을 넘김 (1분 넘은 요청은 버림) */
    fun takeInbox(): JSONArray {
        phoneSeen = System.currentTimeMillis()
        val out = JSONArray()
        val first = inbox.poll(25, TimeUnit.SECONDS)
        phoneSeen = System.currentTimeMillis()
        val list = mutableListOf<JSONObject>()
        if (first != null) list.add(first)
        inbox.drainTo(list)
        for (j in list) if (System.currentTimeMillis() - j.optLong("at") < 60_000L) out.put(j)
        return out
    }

    // ───────── 휴대폰: 태블릿에 계속 물어보기 ─────────

    @Volatile private var polling = false

    fun startPolling(ctx: Context) {
        if (polling) return
        polling = true
        val app = ctx.applicationContext
        thread(name = "inbox", isDaemon = true) {
            while (true) {
                val p = Prefs(app)
                if (!isPhone(app) || !p.forward || p.forwardHost.isBlank() || isSelf(p.forwardHost)) { Thread.sleep(5000); continue }
                try {
                    val c = URL(base(p.forwardHost) + "/inbox?code=" + java.net.URLEncoder.encode(p.forwardCode, "UTF-8"))
                        .openConnection() as HttpURLConnection
                    c.connectTimeout = 5000; c.readTimeout = 35_000
                    val code = c.responseCode
                    if (code == 200) {
                        val arr = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("jobs") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val j = arr.getJSONObject(i)
                            val ph = j.optString("phone")
                            val pl = j.optString("plate").ifBlank { null }
                            if (j.optString("action") == "call") callHere(app, pl, ph, pressedHere = false)
                            else openSms(app, pl ?: "", ph, pressedHere = false)
                        }
                    } else Thread.sleep(5000)
                    c.disconnect()
                } catch (_: Exception) {
                    Thread.sleep(3000)
                }
            }
        }
    }

    // ───────── 휴대폰에서 실제로 전화·문자 ─────────

    /** 번호가 비어 있으면 '휴대폰 연락처에서 차번호로 찾기' */
    private fun who(plate: String?, phone: String) =
        if (phone.isNotBlank()) Phones.pretty(phone) else "${Plates.pretty(plate)} (연락처에서 찾음)"

    private fun callHere(ctx: Context, plate: String?, phone: String, pressedHere: Boolean) {
        if (helperInstalled(ctx)) {
            ctx.sendBroadcast(
                Intent(HELPER_ACTION).setPackage(HELPER_PKG).putExtra("phone", phone).putExtra("plate", plate ?: "")
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                "kr.sy.announcer.permission.CALL"
            )
            Status.post("${who(plate, phone)} 전화 거는 중", false)
            return
        }
        if (phone.isBlank()) {
            Status.post("화면에 전화번호가 없습니다. 연락처에서 찾으려면 '전화·문자 도우미'를 설치하세요.", false)
            return
        }
        // 전화 도우미가 없으면: 여기서 누른 건 전화 화면, 다른 기기에서 온 건 알림
        if (pressedHere) {
            try { ctx.startActivity(dialIntent(phone)); return } catch (_: Exception) {}
        }
        notify(ctx, 3, dialIntent(phone), android.R.drawable.sym_action_call,
            (if (!plate.isNullOrBlank()) "${Plates.pretty(plate)} 고객  " else "고객  ") + Phones.pretty(phone),
            "눌러서 전화 걸기 (전화 도우미를 설치하면 바로 걸립니다)")
    }

    private fun openSms(ctx: Context, plate: String, phone: String, pressedHere: Boolean) {
        val text = Prefs(ctx).smsTemplate.replace("{차번호}", Plates.pretty(plate)).trim()
        if (helperInstalled(ctx)) {
            // 같은 고객에게 10분 안에 두 번 보내지 않음 (실수로 여러 번 눌러도 안전)
            val key = "$plate/$phone"
            val now = System.currentTimeMillis()
            synchronized(recentSms) {
                val last = recentSms[key]
                if (last != null && now - last < 10 * 60 * 1000L) {
                    Status.post("${who(plate, phone)} 에는 10분 안에 이미 완료 문자를 보냈습니다.", false)
                    return
                }
                recentSms[key] = now
            }
            ctx.sendBroadcast(
                Intent(HELPER_SMS).setPackage(HELPER_PKG).putExtra("phone", phone).putExtra("plate", plate).putExtra("text", text)
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                "kr.sy.announcer.permission.CALL"
            )
            val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(java.util.Date())
            Status.post("$t  ${who(plate, phone)} 완료 문자 보냄", false)
            return
        }
        if (phone.isBlank()) {
            Status.post("화면에 전화번호가 없습니다. 연락처에서 찾으려면 '전화·문자 도우미'를 설치하세요.", false)
            return
        }
        val intent = smsIntent(phone, text)
        if (pressedHere) {
            try { ctx.startActivity(intent); Status.post("문자 화면을 열었습니다. 보내기를 누르세요.", false); return }
            catch (_: Exception) {}
        }
        notify(ctx, 4, intent, android.R.drawable.sym_action_email,
            "${Plates.pretty(plate)} 고객  ${Phones.pretty(phone)}", "눌러서 완료 문자 보내기")
    }

    private fun notify(ctx: Context, id: Int, intent: Intent, icon: Int, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "고객 전화·문자", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(ctx, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(id, Notification.Builder(ctx, CH)
            .setSmallIcon(icon).setContentTitle(title).setContentText(text)
            .setContentIntent(pi).setAutoCancel(true).build())
    }

    /** 입력한 '태블릿 주소'가 사실 이 기기 자신의 주소인지 */
    fun isSelf(host: String): Boolean {
        val h = host.removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':')
        return h == AnnounceService.localIp() || h == "127.0.0.1" || h == "localhost"
    }

    private fun base(host: String): String {
        val h = host.removePrefix("http://").removePrefix("https://").substringBefore('/')
        return if (h.contains(':')) "http://$h" else "http://$h:${Prefs.PORT}"
    }

    private fun post(host: String, path: String, body: JSONObject, done: (Int) -> Unit) {
        thread {
            var status = 0
            try {
                val c = URL(base(host) + path).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = 4000; c.readTimeout = 6000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                status = c.responseCode
                c.disconnect()
            } catch (_: Exception) {}
            done(status)
        }
    }
}
