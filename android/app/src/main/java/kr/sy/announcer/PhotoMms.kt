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
    @Volatile private var appCtx: Context? = null

    /** 진행 상황: 휴대폰 화면 + 태블릿·PC 창에도 보냄 (누른 쪽에서 보이게). 끝난 소식은 휴대폰 알림으로도 */
    private fun say(msg: String, busy: Boolean) {
        Status.post(msg, busy)
        val ctx = appCtx ?: return
        Contact.relayStatus(ctx, msg)
        if (!busy && (msg.contains("보냄") || msg.contains("안 됐") || msg.contains("없") || msg.contains("못"))) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, "정비 사진 문자", NotificationManager.IMPORTANCE_HIGH))
            nm.notify(10, Notification.Builder(ctx, CH)
                .setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle("정비 사진 문자").setContentText(msg)
                .setStyle(Notification.BigTextStyle().bigText(msg)).setAutoCancel(true).build())
        }
    }

    private const val CH = "photo"
    private const val HELPER_MMS = "kr.sy.announcer.caller.MMS"
    @Volatile private var busy = false
    fun isSending() = busy || (lastFallback != null && !finished)

    private fun mmsDir(ctx: Context) = File(ctx.cacheDir, "mms").apply { mkdirs() }
    private fun uriOf(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)

    /** info: PC 카호스 화면에서 받은 사진 목록 {"mobile","photos":[{url,type}]} (없으면 휴대폰 카호스 로그인으로) */
    fun send(ctx: Context, plate: String, screenPhone: String?, info: String = "") {
        appCtx = ctx.applicationContext
        if (busy) { say("사진 문자를 보내는 중입니다. 잠시만 기다려 주세요.", false); return }
        if (!Contact.helperInstalled(ctx) || Contact.helperOutdated(ctx)) {
            say("사진 문자를 보내려면 '성열카 매니저 도우미'를 설치(업데이트)하세요.", false); return
        }
        busy = true
        val app = ctx.applicationContext
        appCtx = app
        say("${Plates.pretty(plate)} 카호스에서 정비 사진 찾는 중…", true)
        thread(name = "photo-mms") {
            try { run(app, plate, screenPhone, info) }
            catch (e: Carhos.LoginError) { say(e.message ?: "카호스 로그인 오류", false) }
            catch (e: Exception) { say("사진 문자를 보내지 못했습니다: ${e.message}", false) }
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
        // 1순위: 성열카 매니저로 직접 찍은 정비 사진 (카호스 필요 없음)
        val local = LocalPhotos.list(ctx, plate)
        if (local.isNotEmpty()) {
            val mobile = try { org.json.JSONObject(info).optString("mobile").filter(Char::isDigit) } catch (_: Exception) { "" }
            val phone = mobile.takeIf { Phones.isPhone(it) }
                ?: screenPhone?.filter(Char::isDigit)?.takeIf { Phones.isPhone(it) }
                ?: Contact.lookupBlocking(ctx, plate, "")?.phone?.takeIf { Phones.isPhone(it) }
                ?: return say("${Plates.pretty(plate)} 고객 휴대폰 번호를 찾지 못했습니다. 카호스에서 이 차를 열어 두고 다시 누르세요.", false)
            say("${Plates.pretty(plate)} 찍은 ${LocalPhotos.describe(local)} 준비 중…", true)
            val limit = maxMessageSize(ctx)
            val perPhoto = minOf(300_000, limit - 30_000)
            mmsDir(ctx).listFiles()?.forEach { it.delete() }
            val media = local.mapNotNull { f ->
                try {
                    if (LocalPhotos.isVideo(f)) {
                        // 영상은 찍을 때 문자 한 통 크기 안으로 찍음 (줄이지 않고 그대로)
                        f.readBytes().takeIf { it.size <= limit - 25_000 }?.let { Media("video/mp4", "mp4", it) }
                    } else shrink(f.readBytes(), perPhoto)?.let { Media("image/jpeg", "jpg", it) }
                } catch (_: Exception) { null }
            }
            if (media.isEmpty()) return say("찍은 사진·영상을 읽지 못했습니다.", false)
            if (media.size < local.size) say("${local.size - media.size}개는 문자로 보내기엔 너무 커서 뺐습니다.", true)
            return sendMedia(ctx, plate, plate, phone, media, local)
        }
        // 태블릿이 PC에서 목록을 못 받아 온 이유가 있으면 그대로 보여 줌
        try {
            val err = org.json.JSONObject(info).optString("error")
            if (err.isNotBlank() && !Carhos.loggedIn(ctx)) return say("${Plates.pretty(plate)} 사진 목록 없음: $err", false)
        } catch (_: Exception) {}
        val order = (if (info.isNotBlank()) fromInfo(plate, info) else null)
            ?: (if (Carhos.loggedIn(ctx)) Carhos.findOrder(ctx, plate) else null)
            ?: return say(
                if (Carhos.loggedIn(ctx)) "카호스 최근 정비 목록에서 ${Plates.pretty(plate)} 을(를) 찾지 못했습니다."
                else "${Plates.pretty(plate)} 사진 목록이 없습니다. PC 크롬 카호스에서 이 차량(또는 정비 목록)을 한 번 열어 주세요.", false)
        val phone = order.mobile ?: screenPhone?.takeIf { Phones.isPhone(it) }
            ?: return say("${Plates.pretty(plate)} 고객 휴대폰 번호가 카호스에 없습니다.", false)
        if (order.photos.isEmpty())
            return say("${Plates.pretty(plate)} 에 보낼 정비 사진이 없습니다. (차번호·계기판 사진은 보내지 않음)", false)

        say("${Plates.pretty(plate)} 정비 사진 ${order.photos.size}장 준비 중…", true)
        val limit = maxMessageSize(ctx)
        val perPhoto = minOf(300_000, limit - 30_000)
        val dir = mmsDir(ctx)
        dir.listFiles()?.forEach { it.delete() }
        val jpgs = ArrayList<ByteArray>()
        for (p in order.photos) {
            val raw = download(p.url) ?: continue
            jpgs.add(shrink(raw, perPhoto) ?: continue)
        }
        if (jpgs.isEmpty()) return say("정비 사진을 받지 못했습니다. 인터넷 연결을 확인하세요.", false)
        sendMedia(ctx, plate, order.plate.ifBlank { plate }, phone, jpgs.map { Media("image/jpeg", "jpg", it) }, emptyList())
    }

    /** 문자에 붙일 사진 하나 또는 영상 하나 */
    private class Media(val type: String, val ext: String, val data: ByteArray) {
        val video get() = type.startsWith("video")
    }

    private fun what(media: List<Media>): String {
        val v = media.count { it.video }; val p = media.size - v
        return listOfNotNull(if (p > 0) "사진 ${p}장" else null, if (v > 0) "영상 ${v}개" else null).joinToString("·")
    }

    private fun sendMedia(ctx: Context, plate: String, shownPlate: String, phone: String, jpgs: List<Media>, local: List<File>) {
        val limit = maxMessageSize(ctx)
        val dir = mmsDir(ctx)
        // 문자 한 통에 들어가는 만큼씩 나눠 보냄 (첫 통에만 문구)
        val text = Prefs(ctx).photoTemplate.replace("{차번호}", Plates.pretty(shownPlate)).trim()
        val groups = ArrayList<List<Media>>()
        var cur = ArrayList<Media>(); var size = text.length * 3
        for (j in jpgs) {
            if (cur.isNotEmpty() && size + j.data.size + 2000 > limit - 20_000) { groups.add(cur); cur = ArrayList(); size = 0 }
            cur.add(j); size += j.data.size + 200
        }
        if (cur.isNotEmpty()) groups.add(cur)

        val stamp = System.currentTimeMillis()
        val allImages = ArrayList<Uri>()
        val groupParts = ArrayList<List<MmsPdu.Part>>()
        groups.forEachIndexed { gi, g ->
            val parts = ArrayList<MmsPdu.Part>()
            if (gi == 0 && text.isNotEmpty()) parts.add(MmsPdu.Part("text/plain", "text.txt", text.toByteArray(Charsets.UTF_8)))
            g.forEachIndexed { ii, b ->
                val name = "${if (b.video) "video" else "photo"}${gi + 1}_${ii + 1}.${b.ext}"
                parts.add(MmsPdu.Part(b.type, name, b.data))
                val f = File(dir, name).apply { writeBytes(b.data) }
                allImages.add(uriOf(ctx, f))
            }
            groupParts.add(parts)
        }
        val fb = Fallback(plate, phone, text, allImages, stamp, groupParts,
            IntArray(groupParts.size), BooleanArray(groupParts.size), local = local, what = what(jpgs),
            hasVideo = jpgs.any { it.video })
        lastFallback = fb
        finished = false
        say("${Plates.pretty(plate)} 정비 ${fb.what} 문자 보내는 중… (${Phones.pretty(phone)})", false)
        // 1차: 휴대폰 기본 문자 앱과 같은 형식(사진+배치 정보)으로
        for (gi in groupParts.indices) sendGroup(ctx, fb, gi)
        watch(ctx, fb)
    }

    /** 한 통 보내기 (1차: 기본 문자 앱 형식, 2차: 단순 형식) */
    private fun sendGroup(ctx: Context, fb: Fallback, gi: Int) {
        fb.attempt[gi]++
        val related = fb.attempt[gi] == 1
        val dir = mmsDir(ctx)
        val pdu = File(dir, "send_${fb.stamp}-$gi-${fb.attempt[gi]}.pdu")
            .apply { writeBytes(MmsPdu.sendReq(fb.phone, fb.groupParts[gi], "${fb.stamp}$gi${fb.attempt[gi]}", related)) }
        val uri = uriOf(ctx, pdu)
        // 실제로 파일을 읽는 전화 시스템과 도우미에게 읽기 허락
        for (pkg in listOf(Contact.HELPER_PKG, "com.android.phone", "com.android.mms.service", "com.samsung.android.mms.service")) {
            try { ctx.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        }
        ctx.sendBroadcast(
            // 받는 곳을 정확히 지정 (data를 붙이면 도우미 필터와 안 맞아 전달이 안 됨)
            Intent(HELPER_MMS).setComponent(android.content.ComponentName(Contact.HELPER_PKG, "${Contact.HELPER_PKG}.CallReceiver"))
                .putExtra("uri", uri.toString())
                .putExtra("plate", fb.plate).putExtra("phone", fb.phone)
                .putExtra("part", gi + 1).putExtra("total", fb.groupParts.size)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND),
            "kr.sy.announcer.permission.CALL"
        )
    }

    /** 40초마다 확인: 소식 없는 통은 다른 형식으로 한 번 더, 그래도 안 되면 그때만 알림 */
    private fun watch(ctx: Context, fb: Fallback) {
        thread {
            Thread.sleep(40_000)
            if (lastFallback !== fb || finished) return@thread
            var resent = false
            for (gi in fb.groupParts.indices) if (!fb.sent[gi] && fb.attempt[gi] < 2) { sendGroup(ctx, fb, gi); resent = true }
            if (resent) {
                say("${Plates.pretty(fb.plate)} 사진 문자 다른 방식으로 다시 보내는 중…", false)
                Thread.sleep(40_000)
            }
            if (lastFallback === fb && !finished) {
                finished = true
                // 어디서 멈췄는지 같이 알려 줌
                val why = if (fb.accepted.none { it }) "도우미가 요청을 받지 못함"
                    else "통신사 응답 없음 — 휴대폰 '모바일 데이터'가 켜져 있는지 확인하세요 (사진 문자는 모바일 데이터로 나감)"
                say("사진 문자 자동 발송이 안 됐습니다: $why. 알림을 눌러 보내기만 하세요.", false)
                openComposer(ctx, fb)
            }
        }
    }

    // ───────── 발송 결과 (도우미 → 안내방송 앱) ─────────

    private class Fallback(
        val plate: String, val phone: String, val text: String, val images: List<Uri>, val stamp: Long,
        val groupParts: List<List<MmsPdu.Part>>, val attempt: IntArray, val sent: BooleanArray,
        val accepted: BooleanArray = BooleanArray(groupParts.size),
        val local: List<File> = emptyList(),
        val what: String = "사진 ${images.size}장",
        val hasVideo: Boolean = false
    )
    @Volatile private var lastFallback: Fallback? = null
    @Volatile private var finished = false

    /** 도우미가 휴대폰 문자 시스템에 넘겼음 (아직 통신사 결과는 아님) */
    fun onAccepted(part: Int) {
        val fb = lastFallback ?: return
        val gi = (part - 1).coerceIn(0, fb.groupParts.size - 1)
        fb.accepted[gi] = true
        say("${Plates.pretty(fb.plate)} 사진 문자를 휴대폰 문자 시스템에 넘겼습니다. 통신사 응답 기다리는 중…", true)
    }

    fun onResult(ctx: Context, ok: Boolean, part: Int, total: Int, code: Int) {
        val fb = lastFallback ?: return
        if (finished) return
        val gi = (part - 1).coerceIn(0, fb.groupParts.size - 1)
        if (ok) {
            fb.sent[gi] = true
            if (fb.sent.all { it }) {
                finished = true
                val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(java.util.Date())
                say("$t  ${Plates.pretty(fb.plate)} 정비 사진 문자 보냄 (${Phones.pretty(fb.phone)}, ${fb.what})", false)
                fb.local.forEach { it.delete() } // 보낸 사진은 비움 (다음에 또 안 나가게)
            }
            return
        }
        // 실패: 다른 형식으로 한 번 더 자동으로
        if (fb.attempt[gi] < 2) {
            say("${Plates.pretty(fb.plate)} 사진 문자 다른 방식으로 다시 보내는 중… (오류 $code)", false)
            thread { sendGroup(ctx, fb, gi) }
            return
        }
        finished = true
        say("사진 문자 자동 발송이 안 됐습니다 (오류 $code). 알림을 눌러 보내기만 하세요.", false)
        openComposer(ctx, fb)
    }

    /** 사진·번호·문구가 채워진 문자 화면 (알림으로) */
    private fun openComposer(ctx: Context, fb: Fallback) {
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = if (fb.hasVideo) "*/*" else "image/jpeg"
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
            .setContentTitle("${Plates.pretty(fb.plate)} 정비 ${fb.what}")
            .setContentText("눌러서 ${Phones.pretty(fb.phone)} 에게 보내기")
            .setContentIntent(pi).setAutoCancel(true).build())
    }

    private fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

    // ───────── 사진 받기·줄이기 ─────────

    /** 문자 한 통 최대 크기 (통신사 설정) — 영상은 이 안에 들어가게 찍음 */
    fun maxMessageSize(ctx: Context): Int = try {
        @Suppress("DEPRECATION")
        val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        val v = sm.carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 1_000_000)
        v.coerceIn(280_000, 1_200_000)
    } catch (_: Exception) { 1_000_000 }

    private fun download(url: String): ByteArray? = if (!PhotoCache.photoUrlOk(url)) null else try {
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
        val deg = try {
            when (android.media.ExifInterface(java.io.ByteArrayInputStream(raw))
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (_: Exception) { 0f }
        var target = 1280
        while (true) {
            var sample = 1
            while (max(o.outWidth, o.outHeight) / (sample * 2) >= target) sample *= 2
            val bm = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val scale = target.toFloat() / max(bm.width, bm.height)
            val sc = if (scale < 1f) Bitmap.createScaledBitmap(bm, (bm.width * scale).toInt(), (bm.height * scale).toInt(), true) else bm
            // 휴대폰 사진은 '돌려서 보기' 정보만 붙어 있으므로 실제로 돌려서 보냄 (문자에서 눕지 않게)
            val sb = if (deg != 0f) Bitmap.createBitmap(sc, 0, 0, sc.width, sc.height, android.graphics.Matrix().apply { postRotate(deg) }, true) else sc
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

    private fun smil(parts: List<Part>): ByteArray {
        val sb = StringBuilder()
        sb.append("<smil><head><layout><root-layout/>")
        sb.append("<region id=\"Image\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\" fit=\"meet\"/>")
        sb.append("<region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\" fit=\"scroll\"/>")
        sb.append("</layout></head><body>")
        for (p in parts) {
            if (p.contentType == "text/plain") sb.append("<par dur=\"5000ms\"><text src=\"${p.name}\" region=\"Text\"/></par>")
            else if (p.contentType.startsWith("video")) sb.append("<par><video src=\"${p.name}\" region=\"Image\"/></par>")
            else sb.append("<par dur=\"5000ms\"><img src=\"${p.name}\" region=\"Image\"/></par>")
        }
        sb.append("</body></smil>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /** related=true: 휴대폰 기본 문자 앱과 같은 형식(사진 + SMIL 배치 정보), false: 단순 묶음 */
    fun sendReq(to: String, parts: List<Part>, txId: String, related: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x80)          // 메시지 종류: 보내기
        out.write(0x98); text("T$txId", out)       // 거래 번호
        out.write(0x8D); out.write(0x92)          // 버전 1.2
        out.write(0x89); out.write(0x01); out.write(0x81) // 보내는 사람: 내 번호 자동
        out.write(0x97); text("${to.filter(Char::isDigit)}/TYPE=PLMN", out) // 받는 사람
        out.write(0x8A); out.write(0x80)          // 메시지 등급: 개인
        out.write(0x86); out.write(0x81)          // 전달 확인 안 받음
        out.write(0x90); out.write(0x81)          // 읽음 확인 안 받음
        if (!related) {
            out.write(0x84); out.write(0xA3)      // multipart/mixed
            writeParts(parts, out, false)
            return out.toByteArray()
        }
        // Content-Type: multipart/related; start="<smil>"; type="application/smil"
        val ct = ByteArrayOutputStream()
        ct.write(0xB3)
        ct.write(0x8A); text("<smil>", ct)
        ct.write(0x89); text("application/smil", ct)
        val cb = ct.toByteArray()
        out.write(0x84)
        valueLength(cb.size, out)
        out.write(cb)
        writeParts(listOf(Part("application/smil", "smil.xml", smil(parts))) + parts, out, true)
        return out.toByteArray()
    }

    private fun valueLength(n: Int, out: ByteArrayOutputStream) {
        if (n < 31) out.write(n) else { out.write(31); uintvar(n, out) }
    }

    private fun writeParts(parts: List<Part>, out: ByteArrayOutputStream, withIds: Boolean) {
        uintvar(parts.size, out)
        for (p in parts) {
            val h = ByteArrayOutputStream()
            when (p.contentType) {
                "text/plain" -> { h.write(0x03); h.write(0x83); h.write(0x81); h.write(0xEA) } // text/plain; charset=utf-8
                "image/jpeg" -> h.write(0x9E)
                else -> text(p.contentType, h)        // application/smil
            }
            if (withIds) {
                val id = if (p.contentType == "application/smil") "<smil>" else "<${p.name.substringBeforeLast('.')}>"
                h.write(0xC0); h.write(0x22); text(id, h)   // Content-ID: "<...>"
            }
            h.write(0x8E); text(p.name, h)         // Content-Location
            val hb = h.toByteArray()
            uintvar(hb.size, out)
            uintvar(p.data.size, out)
            out.write(hb)
            out.write(p.data)
        }
    }
}
