package kr.sy.announcer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * 카호스에 등록된 정비 사진을 고객에게 사진 문자(MMS)로 보냄.
 *  1. 카호스에서 그 차량의 사진 목록 + 고객 번호 가져오기 (차번호·계기판 사진은 제외)
 *  2. 사진을 받아 문자 크기에 맞게 줄이기
 *  3. 사진 문자 파일을 만들어 '도우미' 앱이 발송 (안내방송 앱은 문자 권한이 없음 — 삼성 보안 때문)
 *  4. 자동 발송이 안 되면 사진이 붙은 문자 화면을 알림으로 띄움 (보내기만 누르면 됨)
 */
object PhotoMms {
    private const val CH = "photo"
    private const val HELPER_MMS = "kr.sy.announcer.caller.MMS"
    @Volatile private var busy = false

    private fun mmsDir(ctx: Context) = File(ctx.cacheDir, "mms").apply { mkdirs() }
    private fun uriOf(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)

    /** info: PC 카호스 화면에서 받은 사진 목록 {"mobile","photos":[{url,type}]} (없으면 휴대폰 카호스 로그인으로) */
    fun send(ctx: Context, plate: String, screenPhone: String?, info: String = "") {
        if (busy) { Status.post("사진 문자를 보내는 중입니다. 잠시만 기다려 주세요.", false); return }
        if (!Contact.helperInstalled(ctx) || Contact.helperOutdated(ctx)) {
            Status.post("사진 문자를 보내려면 '성열카 매니저 도우미'를 설치(업데이트)하세요.", false); return
        }
        busy = true
        val app = ctx.applicationContext
        Status.post("${Plates.pretty(plate)} 카호스에서 정비 사진 찾는 중…", true)
        thread(name = "photo-mms") {
            try { run(app, plate, screenPhone, info) }
            catch (e: Carhos.LoginError) { Status.post(e.message ?: "카호스 로그인 오류", false) }
            catch (e: Exception) { Status.post("사진 문자를 보내지 못했습니다: ${e.message}", false) }
            finally { busy = false }
        }
    }

    private fun fromInfo(plate: String, info: String): Carhos.Order? = try {
        val o = org.json.JSONObject(info)
        val arr = PhotoCache.clean(o.optJSONArray("photos"))
        val photos = (0 until arr.length()).map { arr.getJSONObject(it) }.map { Carhos.Photo(it.getString("url"), it.optString("type")) }
        Carhos.Order(0, o.optString("plate").ifBlank { plate }, "", o.optString("mobile").filter(Char::isDigit).ifBlank { null }, photos)
    } catch (_: Exception) { null }

    private fun run(ctx: Context, plate: String, screenPhone: String?, info: String) {
        // 태블릿이 PC에서 목록을 못 받아 온 이유가 있으면 그대로 보여 줌
        try {
            val err = org.json.JSONObject(info).optString("error")
            if (err.isNotBlank() && !Carhos.loggedIn(ctx)) return Status.post("${Plates.pretty(plate)} 사진 목록 없음: $err", false)
        } catch (_: Exception) {}
        val order = (if (info.isNotBlank()) fromInfo(plate, info) else null)
            ?: (if (Carhos.loggedIn(ctx)) Carhos.findOrder(ctx, plate) else null)
            ?: return Status.post(
                if (Carhos.loggedIn(ctx)) "카호스 최근 정비 목록에서 ${Plates.pretty(plate)} 을(를) 찾지 못했습니다."
                else "${Plates.pretty(plate)} 사진 목록이 없습니다. PC 크롬 카호스에서 이 차량(또는 정비 목록)을 한 번 열어 주세요.", false)
        val phone = order.mobile ?: screenPhone?.takeIf { Phones.isPhone(it) }
            ?: return Status.post("${Plates.pretty(plate)} 고객 휴대폰 번호가 카호스에 없습니다.", false)
        if (order.photos.isEmpty())
            return Status.post("${Plates.pretty(plate)} 에 보낼 정비 사진이 없습니다. (차번호·계기판 사진은 보내지 않음)", false)

        Status.post("${Plates.pretty(plate)} 정비 사진 ${order.photos.size}장 준비 중…", true)
        val limit = maxMessageSize(ctx)
        val perPhoto = minOf(300_000, limit - 30_000)
        val dir = mmsDir(ctx)
        dir.listFiles()?.forEach { it.delete() }
        val jpgs = ArrayList<ByteArray>()
        for (p in order.photos) {
            val raw = download(p.url) ?: continue
            jpgs.add(shrink(raw, perPhoto) ?: continue)
        }
        if (jpgs.isEmpty()) return Status.post("정비 사진을 받지 못했습니다. 인터넷 연결을 확인하세요.", false)

        // 문자 한 통에 들어가는 만큼씩 나눠 보냄 (첫 통에만 문구)
        val text = Prefs(ctx).photoTemplate.replace("{차번호}", Plates.pretty(order.plate.ifBlank { plate })).trim()
        val groups = ArrayList<List<ByteArray>>()
        var cur = ArrayList<ByteArray>(); var size = text.length * 3
        for (j in jpgs) {
            if (cur.isNotEmpty() && size + j.size + 2000 > limit - 20_000) { groups.add(cur); cur = ArrayList(); size = 0 }
            cur.add(j); size += j.size + 200
        }
        if (cur.isNotEmpty()) groups.add(cur)

        val stamp = System.currentTimeMillis()
        val allImages = ArrayList<Uri>()
        val fb = Fallback(plate, phone, text, allImages, stamp)
        lastFallback = fb
        finished = false
        groups.forEachIndexed { gi, g ->
            val parts = ArrayList<MmsPdu.Part>()
            if (gi == 0 && text.isNotEmpty()) parts.add(MmsPdu.Part("text/plain", "text.txt", text.toByteArray(Charsets.UTF_8)))
            g.forEachIndexed { ii, b ->
                val name = "photo${gi + 1}_${ii + 1}.jpg"
                parts.add(MmsPdu.Part("image/jpeg", name, b))
                val f = File(dir, name).apply { writeBytes(b) }
                allImages.add(uriOf(ctx, f))
            }
            val pdu = File(dir, "send_$stamp-$gi.pdu").apply { writeBytes(MmsPdu.sendReq(phone, parts, "$stamp$gi")) }
            val uri = uriOf(ctx, pdu)
            // 실제로 파일을 읽는 전화 시스템과 도우미에게 읽기 허락
            for (pkg in listOf(Contact.HELPER_PKG, "com.android.phone", "com.android.mms.service", "com.samsung.android.mms.service")) {
                try { ctx.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            }
            ctx.sendBroadcast(
                Intent(HELPER_MMS).setPackage(Contact.HELPER_PKG)
                    .putExtra("uri", uri.toString())
                    .putExtra("plate", plate).putExtra("phone", phone)
                    .putExtra("part", gi + 1).putExtra("total", groups.size)
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .setData(uri),
                "kr.sy.announcer.permission.CALL"
            )
        }
        Status.post("${Plates.pretty(plate)} 정비 사진 ${jpgs.size}장 문자 보내는 중… (${Phones.pretty(phone)})", false)
        // 45초 안에 '보냈음' 소식이 없으면 (도우미가 못 받았거나 휴대폰이 막음) 사진 붙은 문자 화면을 알림으로
        thread {
            Thread.sleep(45_000)
            if (lastFallback === fb && !finished) {
                finished = true
                Status.post("사진 문자 자동 발송이 확인되지 않습니다. 알림을 눌러 보내기만 하세요.", false)
                openComposer(ctx, fb)
            }
        }
    }

    // ───────── 발송 결과 (도우미 → 안내방송 앱) ─────────

    private data class Fallback(val plate: String, val phone: String, val text: String, val images: List<Uri>, val stamp: Long)
    @Volatile private var lastFallback: Fallback? = null
    @Volatile private var finished = false

    fun onResult(ctx: Context, ok: Boolean, part: Int, total: Int, code: Int) {
        val fb = lastFallback
        if (finished) return
        if (ok) {
            if (part >= total) {
                finished = true
                val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(java.util.Date())
                Status.post("$t  ${fb?.let { Plates.pretty(it.plate) } ?: ""} 정비 사진 문자 보냄" +
                        (fb?.let { " (${Phones.pretty(it.phone)}, 사진 ${it.images.size}장)" } ?: ""), false)
            }
            return
        }
        if (fb == null) return
        finished = true
        Status.post("사진 문자 자동 발송이 안 됐습니다 (오류 $code). 알림을 눌러 보내기만 하세요.", false)
        openComposer(ctx, fb)
    }

    /** 사진·번호·문구가 채워진 문자 화면 (알림으로) */
    private fun openComposer(ctx: Context, fb: Fallback) {
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(fb.images))
            putExtra("address", fb.phone)
            putExtra("sms_body", fb.text)
            putExtra(Intent.EXTRA_TEXT, fb.text)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (installed(ctx, "com.samsung.android.messaging")) setPackage("com.samsung.android.messaging")
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "정비 사진 문자", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(ctx, 9, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(9, Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("${Plates.pretty(fb.plate)} 정비 사진 ${fb.images.size}장")
            .setContentText("눌러서 ${Phones.pretty(fb.phone)} 에게 보내기")
            .setContentIntent(pi).setAutoCancel(true).build())
    }

    private fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

    // ───────── 사진 받기·줄이기 ─────────

    private fun maxMessageSize(ctx: Context): Int = try {
        @Suppress("DEPRECATION")
        val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        val v = sm.carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 1_000_000)
        v.coerceIn(280_000, 1_200_000)
    } catch (_: Exception) { 1_000_000 }

    private fun download(url: String): ByteArray? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000
        val b = c.inputStream.use { it.readBytes() }
        c.disconnect(); b
    } catch (_: Exception) { null }

    /** 긴 쪽 1280px 이하, 지정 크기 이하가 될 때까지 화질·크기를 낮춤 */
    private fun shrink(raw: ByteArray, maxBytes: Int): ByteArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
        if (o.outWidth <= 0) return null
        var target = 1280
        while (true) {
            var sample = 1
            while (max(o.outWidth, o.outHeight) / (sample * 2) >= target) sample *= 2
            val bm = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val scale = target.toFloat() / max(bm.width, bm.height)
            val sb = if (scale < 1f) Bitmap.createScaledBitmap(bm, (bm.width * scale).toInt(), (bm.height * scale).toInt(), true) else bm
            for (q in intArrayOf(80, 70, 60, 50)) {
                val out = ByteArrayOutputStream()
                sb.compress(Bitmap.CompressFormat.JPEG, q, out)
                if (out.size() <= maxBytes) return out.toByteArray()
            }
            if (target <= 640) return null
            target = (target * 0.75).toInt()
        }
    }
}

/** 사진 문자(MMS) 보내기 파일 만들기 (휴대폰 문자 표준 형식 'M-Send.req') */
object MmsPdu {
    class Part(val contentType: String, val name: String, val data: ByteArray)

    private fun uintvar(v: Int, out: ByteArrayOutputStream) {
        val bytes = ArrayList<Int>()
        var x = v
        bytes.add(x and 0x7F); x = x ushr 7
        while (x > 0) { bytes.add((x and 0x7F) or 0x80); x = x ushr 7 }
        for (b in bytes.reversed()) out.write(b)
    }

    private fun text(s: String, out: ByteArrayOutputStream) {
        out.write(s.toByteArray(Charsets.US_ASCII)); out.write(0)
    }

    fun sendReq(to: String, parts: List<Part>, txId: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x80)          // 메시지 종류: 보내기
        out.write(0x98); text("T$txId", out)       // 거래 번호
        out.write(0x8D); out.write(0x92)          // 버전 1.2
        out.write(0x89); out.write(0x01); out.write(0x81) // 보내는 사람: 내 번호 자동
        out.write(0x97); text("${to.filter(Char::isDigit)}/TYPE=PLMN", out) // 받는 사람
        out.write(0x84); out.write(0xA3)          // 내용 종류: 여러 부분(multipart/mixed)
        uintvar(parts.size, out)
        for (p in parts) {
            val h = ByteArrayOutputStream()
            if (p.contentType == "text/plain") {
                // text/plain; charset=utf-8
                h.write(0x03); h.write(0x83); h.write(0x81); h.write(0xEA)
            } else {
                h.write(0x9E)                      // image/jpeg
            }
            h.write(0x8E); text(p.name, h)         // Content-Location
            val hb = h.toByteArray()
            uintvar(hb.size, out)
            uintvar(p.data.size, out)
            out.write(hb)
            out.write(p.data)
        }
        return out.toByteArray()
    }
}
