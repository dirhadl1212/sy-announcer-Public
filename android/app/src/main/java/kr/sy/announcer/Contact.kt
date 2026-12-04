package kr.sy.announcer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.telephony.SmsManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 고객 전화 걸기 / 완료 문자 보내기.
 * 실제 전화·문자는 항상 휴대폰에서 나감.
 *  - 휴대폰에서 누르면: 바로 전화 / 바로 문자
 *  - 태블릿·PC에서 누르면: 태블릿 → 휴대폰으로 전달 → 휴대폰에 '전화 걸기' 알림 / 문자 발송
 */
object Contact {
    private const val CH = "call"
    private val recentSms = HashMap<String, Long>()

    /** 이 기기가 전화를 걸 수 있는 휴대폰인지 */
    fun isPhone(ctx: Context) = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    private fun granted(ctx: Context, perm: String) =
        ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    private fun callIntent(ctx: Context, phone: String): Intent {
        val action = if (granted(ctx, Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return Intent(action, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    // ───────── 누른 쪽 ─────────

    /** 플로팅 창·PC에서 '전화 걸기'를 누름 */
    fun call(ctx: Context, plate: String?, phone: String) {
        if (isPhone(ctx)) {
            try { ctx.startActivity(callIntent(ctx, phone)) }
            catch (_: Exception) { notifyCall(ctx, plate, phone) }
            return
        }
        route(ctx, "call", plate, phone, "휴대폰으로 전화 연결을 보냈습니다. 휴대폰 알림을 누르세요.")
    }

    /** '완료 문자 보내기'를 누름 */
    fun sms(ctx: Context, plate: String, phone: String) {
        if (isPhone(ctx)) { sendSms(ctx, plate, phone); return }
        route(ctx, "sms", plate, phone, "휴대폰으로 문자 발송을 요청했습니다.")
    }

    /** 태블릿이면 등록된 휴대폰으로, 휴대폰 설정을 쓰는 기기면 태블릿으로 보냄 */
    private fun route(ctx: Context, action: String, plate: String?, phone: String, okMsg: String) {
        val p = Prefs(ctx)
        val (host, code) = when {
            p.forward && p.forwardHost.isNotBlank() -> p.forwardHost to p.forwardCode
            p.phoneHost.isNotBlank() -> p.phoneHost to p.phoneCode
            else -> {
                Status.post("연결된 휴대폰이 없습니다. 휴대폰 앱에서 '태블릿으로 보내기'를 설정하세요.", false)
                return
            }
        }
        post(host, "/$action", JSONObject().put("code", code).put("plate", plate ?: "").put("phone", phone)) { ok, status ->
            Status.post(
                when {
                    ok -> okMsg
                    status == 403 -> "연결 코드가 맞지 않습니다."
                    status == 409 -> "태블릿에 연결된 휴대폰이 없습니다. 휴대폰 앱을 켜 두세요."
                    else -> "휴대폰(또는 태블릿)에 연결하지 못했습니다."
                }, false
            )
        }
    }

    // ───────── 받는 쪽 (HttpServer에서 호출) ─────────

    /** /call, /sms 요청 처리. 반환: HTTP 상태 코드 */
    fun handle(ctx: Context, action: String, plate: String?, phone: String): Int {
        if (isPhone(ctx)) {
            if (action == "call") notifyCall(ctx, plate, phone) else sendSms(ctx, plate ?: "", phone)
            return 200
        }
        // 태블릿: 등록된 휴대폰으로 넘김
        val p = Prefs(ctx)
        if (p.phoneHost.isBlank()) return 409
        post(p.phoneHost, "/$action", JSONObject().put("code", p.phoneCode).put("plate", plate ?: "").put("phone", phone)) { ok, _ ->
            if (!ok) Status.post("휴대폰에 연결하지 못했습니다. 휴대폰 앱이 켜져 있는지 확인하세요.", false)
        }
        return 200
    }

    private fun notifyCall(ctx: Context, plate: String?, phone: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "고객 전화 연결", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(
            ctx, phone.hashCode(), callIntent(ctx, phone),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = (if (!plate.isNullOrBlank()) "${Plates.pretty(plate)} 고객  " else "고객  ") + Phones.pretty(phone)
        nm.notify(3, Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(title)
            .setContentText("눌러서 전화 걸기")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_CALL)
            .build())
    }

    private fun sendSms(ctx: Context, plate: String, phone: String) {
        val key = "$plate/$phone"
        val now = System.currentTimeMillis()
        synchronized(recentSms) {
            val last = recentSms[key]
            if (last != null && now - last < 10 * 60 * 1000L) {
                Status.post("${Phones.pretty(phone)} 에 10분 안에 이미 문자를 보냈습니다.", false)
                return
            }
            recentSms[key] = now
        }
        val text = Prefs(ctx).smsTemplate.replace("{차번호}", Plates.pretty(plate)).trim()
        if (!granted(ctx, Manifest.permission.SEND_SMS)) {
            // 권한이 없으면 문자 앱을 문구 채운 상태로 열어 줌 (보내기만 누르면 됨)
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone"))
                .putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) {}
            Status.post("문자 권한이 없어 문자 앱을 열었습니다. 보내기를 누르세요.", false)
            return
        }
        try {
            @Suppress("DEPRECATION")
            val sm = if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sm.divideMessage(text)
            if (parts.size > 1) sm.sendMultipartTextMessage(phone, null, parts, null, null)
            else sm.sendTextMessage(phone, null, text, null, null)
            val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(java.util.Date())
            Status.post("$t  ${Phones.pretty(phone)} 완료 문자 보냄", false)
        } catch (e: Exception) {
            synchronized(recentSms) { recentSms.remove(key) }
            Status.post("문자를 보내지 못했습니다: ${e.message}", false)
        }
    }

    // ───────── 휴대폰 → 태블릿 등록 ─────────

    /** 휴대폰이 1분마다 태블릿에 '나 여기 있다'고 알림 → 태블릿·PC에서 누른 전화·문자가 휴대폰으로 옴 */
    fun register(ctx: Context) {
        val p = Prefs(ctx)
        if (!isPhone(ctx) || !p.forward || p.forwardHost.isBlank()) return
        post(p.forwardHost, "/register", JSONObject().put("code", p.forwardCode).put("myCode", p.code)) { _, _ -> }
    }

    private fun base(host: String): String {
        val h = host.removePrefix("http://").removePrefix("https://").substringBefore('/')
        return if (h.contains(':')) "http://$h" else "http://$h:${Prefs.PORT}"
    }

    private fun post(host: String, path: String, body: JSONObject, done: (Boolean, Int) -> Unit) {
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
            done(status == 200, status)
        }
    }
}
