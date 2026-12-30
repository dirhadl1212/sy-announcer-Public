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
    private const val HELPER_SAVE = "kr.sy.announcer.caller.SAVE"
    private const val HELPER_LOOKUP = "kr.sy.announcer.caller.LOOKUP"
    private const val HELPER_MISSED = "kr.sy.announcer.caller.MISSED"
    private val recentSms = HashMap<String, Long>()

    /** 이 기기가 전화를 걸 수 있는 휴대폰인지 */
    fun isPhone(ctx: Context) = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun helperInstalled(ctx: Context) = try {
        ctx.packageManager.getPackageInfo(HELPER_PKG, 0); true
    } catch (_: Exception) { false }

    /** 도우미가 안내방송 앱보다 옛 버전인지 (둘은 항상 같은 번호로 함께 빌드됨) */
    @Suppress("DEPRECATION")
    fun helperOutdated(ctx: Context): Boolean = try {
        val h = ctx.packageManager.getPackageInfo(HELPER_PKG, 0)
        val hc = if (android.os.Build.VERSION.SDK_INT >= 28) h.longVersionCode else h.versionCode.toLong()
        hc < HELPER_VERSION
    } catch (_: Exception) { false }

    /** 도우미 최신 번호 (caller/build.gradle.kts의 versionCode와 같게). 도우미가 실제로 바뀔 때만 올림 */
    const val HELPER_VERSION = 30003L

    private fun dialIntent(phone: String): Intent =
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun smsIntent(phone: String, text: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone"))
            .putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // ───────── 누른 쪽 ─────────

    /** 플로팅 창에서 '전화'를 누름 */
    /** 이 기기에서 직접 전화·문자를 낼지: 담당 휴대폰이거나, 연결된 휴대폰 없이 혼자 쓰는 휴대폰 */
    private fun dialsHere(ctx: Context) = isPhone(ctx) && (Prefs(ctx).forward || !phoneOnline())

    fun call(ctx: Context, plate: String?, phone: String, info: String = "") {
        if (dialsHere(ctx)) { callHere(ctx, plate, phone, info, pressedHere = true); return }
        send(ctx, "call", plate, phone, info)
    }

    /** '완료 문자'를 누름 */
    fun sms(ctx: Context, plate: String, phone: String, info: String = "") {
        if (dialsHere(ctx)) { openSms(ctx, plate, phone, info, pressedHere = true); return }
        send(ctx, "sms", plate, phone, info)
    }

    /** 카호스에서 고객(차번호+휴대폰 번호)을 보면 휴대폰 연락처에 자동 저장 (조용히, 같은 고객은 한 번만) */
    private val savedKeys = HashMap<String, Long>() // 같은 고객은 5분에 한 번만
    fun save(ctx: Context, plate: String, phone: String, info: String) {
        if (!phone.startsWith("01") || phone.length !in 10..11) return
        synchronized(savedKeys) {
            val k = "$plate/$phone"
            val last = savedKeys[k]
            if (last != null && System.currentTimeMillis() - last < 5 * 60_000L) return
            savedKeys[k] = System.currentTimeMillis()
        }
        if (dialsHere(ctx)) { saveHere(ctx, plate, phone, info); return }
        send(ctx, "save", plate, phone, info, quiet = true)
    }

    // ───────── 못 받은 손님 +1 (차번호와 상관없이 개수만, 기록은 휴대폰 도우미에 저장) ─────────

    fun missed(ctx: Context) {
        if (dialsHere(ctx)) { missedHere(ctx); return }
        send(ctx, "missed", null, "", "")
    }

    private fun missedHere(ctx: Context) {
        if (!helperInstalled(ctx) || helperOutdated(ctx)) {
            say(ctx, "못 받은 손님 기록은 휴대폰 '성열카 매니저 도우미'를 새 버전으로 업데이트해야 저장됩니다.")
            return
        }
        ctx.sendBroadcast(
            Intent(HELPER_MISSED).setPackage(HELPER_PKG).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
            "kr.sy.announcer.permission.CALL"
        )
    }

    /** 도우미가 저장하고 오늘 개수를 알려 줌 → 휴대폰·태블릿·PC 창에 표시 */
    fun onMissed(ctx: Context, today: Int) {
        val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(java.util.Date())
        say(ctx, "$t  못 받은 손님 기록 ✓ 오늘 ${today}대")
    }

    /** 이 기기 창에 표시 + (휴대폰이면) 태블릿·PC 창에도 */
    private fun say(ctx: Context, msg: String) {
        val p = Prefs(ctx)
        if (p.forward && p.forwardHost.isNotBlank() && !isSelf(p.forwardHost)) Status.post(msg, false)
        relayStatus(ctx, msg)
    }

    // ───────── 화면에 번호가 없는 차량: 휴대폰 연락처에서 찾아 표시 ─────────

    /** 연락처에서 찾은 결과. phone이 ""이면 연락처에 없음 */
    data class Found(val phone: String, val strong: Boolean, val name: String, val at: Long = System.currentTimeMillis()) {
        /** 10분 지났거나, 번호는 있는데 연락처 이름이 비어 있으면(옛 버전이 보낸 것) 다시 찾기 */
        val stale get() = System.currentTimeMillis() - at > (if (phone.isEmpty()) 60_000L else 10 * 60_000L) ||
            (phone.isNotEmpty() && name.isEmpty())
    }
    /** 차번호 → 찾은 결과 */
    private val found = java.util.concurrent.ConcurrentHashMap<String, Found>()
    private val asked = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** 찾은 번호가 오면 플로팅 창을 다시 그림 */
    @Volatile var onFoundListener: (() -> Unit)? = null

    fun foundFor(plate: String?): Found? = plate?.let { found[it] }?.takeIf { it.phone.isNotEmpty() }

    /** 연락처에서 찾아 달라고 요청 (같은 차는 1분에 한 번) */
    fun lookup(ctx: Context, plate: String, info: String) {
        if (found[plate]?.stale == false) return
        val now = System.currentTimeMillis()
        val last = asked[plate]
        if (last != null && now - last < 60_000L) return
        asked[plate] = now
        if (dialsHere(ctx)) {
            if (!helperInstalled(ctx) || helperOutdated(ctx)) {
                Status.post("연락처에서 찾으려면 '전화·문자 도우미'를 새 버전으로 업데이트하세요.", false); return
            }
            lookupHere(ctx, plate, info)
        } else send(ctx, "lookup", plate, "", info, quiet = true)
        // 10초 안에 답이 없으면 알려 줌
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (found[plate]?.stale != false) Status.post("휴대폰이 연락처 찾기에 답하지 않습니다. 휴대폰의 안내방송 앱과 '전화·문자 도우미'를 둘 다 새 버전으로 업데이트하세요.", false)
        }, 10_000L)
    }

    private fun lookupHere(ctx: Context, plate: String, info: String) {
        if (!helperInstalled(ctx)) return
        ctx.sendBroadcast(
            Intent(HELPER_LOOKUP).setPackage(HELPER_PKG).putExtra("plate", plate).putExtra("info", info)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
            "kr.sy.announcer.permission.CALL"
        )
    }

    /** 도우미(휴대폰)나 휴대폰→태블릿으로 찾은 결과가 옴 */
    fun onFound(ctx: Context, plate: String, phone: String, strong: Boolean, name: String = "") {
        found[plate] = Found(phone, strong, name)
        onFoundListener?.invoke()
        Status.post(if (phone.isEmpty()) "${Plates.pretty(plate)}: 휴대폰 연락처에도 번호가 없습니다."
            else "${Plates.pretty(plate)}: 휴대폰 연락처에서 ${Phones.pretty(phone)} 찾음", false)
        // 휴대폰이면 태블릿에도 알려 줌 (태블릿·PC 플로팅 창에 표시)
        val p = Prefs(ctx)
        if (isPhone(ctx) && p.forward && p.forwardHost.isNotBlank() && !isSelf(p.forwardHost)) {
            post(p.forwardHost, "/found", JSONObject().put("code", p.forwardCode).put("plate", plate)
                .put("phone", phone).put("strong", strong).put("name", name)) {}
        }
    }

    /** PC가 물어봄: 이미 찾았으면 바로, 아니면 휴대폰에 물어보고 최대 10초 기다림 */
    fun lookupBlocking(ctx: Context, plate: String, info: String, needStrong: Boolean = false): Found? {
        val old = found[plate]
        // PC 화면에는 차 이름이 잘 보이므로, 전에 '못 찾음'이었으면 PC 글로 다시 찾아봄
        // (카호스 입고는 확실한 번호만 쓰므로, 전에 뒤 4자리로만 맞았으면 지금 차 화면 글로 다시 찾아봄)
        if (old != null && !old.stale && old.phone.isNotEmpty() && (old.strong || !needStrong)) return old
        if (old != null && (old.phone.isEmpty() || needStrong)) found.remove(plate)
        asked.remove(plate)
        lookup(ctx, plate, info)
        val until = System.currentTimeMillis() + 10_000L
        while (System.currentTimeMillis() < until) {
            found[plate]?.let { if (it !== old) return it }
            Thread.sleep(250)
        }
        if (old != null) return old
        asked.remove(plate) // 못 받았으면 다음에 다시 물어볼 수 있게
        return null
    }

    // ───────── 연락처 저장 결과 (휴대폰 도우미 → 안내방송 앱 알림, 태블릿·PC 플로팅 창) ─────────

    private val saveResults = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun saveMessage(plate: String, kind: String, name: String) = when (kind) {
        "saved" -> "연락처 저장 성공: $name"
        "exists" -> "${Plates.pretty(plate)}: 이미 같은 이름으로 연락처에 있음 ($name)"
        "nomodel" -> "${Plates.pretty(plate)}: 화면에서 차 이름을 못 찾아 연락처 저장 안 함"
        else -> "${Plates.pretty(plate)}: 연락처 저장 실패"
    }

    fun onSaved(ctx: Context, plate: String, phone: String, kind: String, name: String) {
        val msg = saveMessage(plate, kind, name)
        saveResults["$plate/$phone"] = msg
        // 카호스 입고 처리 중(고객 등록 화면 등)에는 '차 이름 못 찾음' 같은 글이 입고 진행·멈춤 이유를 가리지 않게 함
        if (kind != "saved" && Intakes.recent()) return
        Status.post(msg, false)
        val p = Prefs(ctx)
        // 이미 연락처에 있는 경우는 알릴 필요 없음 (화면 표시만)
        if (kind == "exists") return
        if (isPhone(ctx)) {
            // 휴대폰: 안내방송 앱 알림
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("saved", "연락처 저장", NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(("saved$plate").hashCode(), Notification.Builder(ctx, "saved")
                .setSmallIcon(if (kind == "saved") android.R.drawable.ic_menu_save else android.R.drawable.ic_dialog_info)
                .setContentTitle(if (kind == "saved") "연락처 저장 성공" else "연락처 저장 안 함")
                .setContentText(msg).setAutoCancel(true).build())
            // 태블릿에도 알려 줌 (태블릿·PC 플로팅 창에 표시)
            if (p.forward && p.forwardHost.isNotBlank() && !isSelf(p.forwardHost)) {
                post(p.forwardHost, "/saved", JSONObject().put("code", p.forwardCode).put("plate", plate)
                    .put("phone", phone).put("kind", kind).put("name", name)) {}
            }
        }
    }

    /** PC가 저장을 요청했을 때: 결과가 올 때까지 최대 12초 기다림 */
    fun saveBlocking(ctx: Context, plate: String, phone: String, info: String): String? {
        val k = "$plate/$phone"
        saveResults.remove(k)
        save(ctx, plate, phone, info)
        val until = System.currentTimeMillis() + 12_000L
        while (System.currentTimeMillis() < until) {
            saveResults[k]?.let { return it }
            Thread.sleep(250)
        }
        return null
    }

    /** 태블릿이면 보관함에 넣고, 태블릿으로 보내는 기기면 태블릿에 보냄 */
    private fun send(ctx: Context, action: String, plate: String?, phone: String, info: String, quiet: Boolean = false) {
        val p = Prefs(ctx)
        if (p.forward && p.forwardHost.isNotBlank() && !isSelf(p.forwardHost)) {
            post(p.forwardHost, "/$action", JSONObject().put("code", p.forwardCode).put("plate", plate ?: "").put("phone", phone).put("info", info)) { status ->
                if (!quiet) Status.post(result(action, status), false)
                if (action == "save" && status != 200) forget(plate, phone)
            }
        } else {
            val st = handle(ctx, action, plate, phone, info)
            if (!quiet) Status.post(result(action, st), false)
            if (action == "save" && st != 200) forget(plate, phone)
        }
    }

    /** 휴대폰의 진행 상황을 태블릿으로 (태블릿은 자기 창 + PC 창에 표시) */
    fun relayStatus(ctx: Context, msg: String) {
        val p = Prefs(ctx)
        if (p.forward && p.forwardHost.isNotBlank() && !isSelf(p.forwardHost)) {
            post(p.forwardHost, "/status", JSONObject().put("code", p.forwardCode).put("msg", msg.take(300))) {}
        } else showStatusEverywhere(msg)
    }

    /** 보안 알림을 휴대폰에도 (태블릿이 공격받았을 때) */
    fun securityAlert(ctx: Context, msg: String) {
        if (!Prefs(ctx).forward && phoneOnline())
            inbox.offer(JSONObject().put("action", "alert").put("phone", "").put("info", msg).put("at", System.currentTimeMillis()))
    }

    /** 태블릿이 진행 상황을 태블릿 창 + PC 창 + 휴대폰 화면에 (휴대폰에서 눌렀을 때도 보이게) */
    private fun hubSay(msg: String, busy: Boolean) {
        Status.post(msg, busy)
        if (pcOnline()) pcInbox.offer(JSONObject().put("action", "status").put("msg", msg).put("at", System.currentTimeMillis()))
        if (phoneOnline()) inbox.offer(JSONObject().put("action", "status").put("phone", "").put("info", msg).put("at", System.currentTimeMillis()))
    }

    /** 태블릿: 받은 소식을 태블릿 창과 PC 창에 */
    fun showStatusEverywhere(msg: String) {
        Status.post(msg, false)
        if (pcOnline()) pcInbox.offer(JSONObject().put("action", "status").put("msg", msg).put("at", System.currentTimeMillis()))
    }

    /** 정비 사진 문자: 휴대폰이면 바로, 태블릿·PC 쪽이면 휴대폰으로 넘김 */
    fun photo(ctx: Context, plate: String, phone: String) {
        // 이 휴대폰으로 직접 찍은 사진이 있고 고객 번호를 알면 바로 보냄 (카호스·태블릿 필요 없음)
        if (dialsHere(ctx) && LocalPhotos.count(ctx, plate) > 0 && (Phones.isPhone(phone) || !Prefs(ctx).forward)) {
            PhotoMms.send(ctx, plate, phone.ifBlank { null }, ""); return
        }
        // 휴대폰에 카호스 로그인이 있으면 바로, 없으면 태블릿(PC 카호스 화면에서 받은 사진 목록 보관)을 거쳐서
        if (dialsHere(ctx) && (Carhos.loggedIn(ctx) || !Prefs(ctx).forward)) {
            if (!Carhos.loggedIn(ctx)) {
                Status.post("사진 문자는 태블릿·PC를 거쳐야 합니다. 이 휴대폰의 '방송 스피커'를 '태블릿으로 보내기'로 설정하세요.", false); return
            }
            PhotoMms.send(ctx, plate, phone.ifBlank { null }, ""); return
        }
        send(ctx, "photo", plate, phone, "")
    }

    /** 저장 요청이 휴대폰까지 못 갔으면 다음에 다시 보내게 */
    private fun forget(plate: String?, phone: String) {
        synchronized(savedKeys) { savedKeys.remove("$plate/$phone") }
    }

    private fun result(action: String, status: Int) = when (status) {
        200 -> when (action) {
            "call" -> "휴대폰에서 전화를 겁니다."
            "missed" -> "못 받은 손님 기록을 휴대폰으로 보냈습니다."
            "photo" -> "휴대폰에서 정비 사진 문자를 보냅니다. (결과는 휴대폰 성열카 매니저에 표시)"
            else -> "휴대폰에서 완료 문자를 보냅니다."
        }
        403 -> "연결 코드가 맞지 않습니다."
        409 -> "휴대폰이 연결되어 있지 않습니다. 휴대폰 앱이 켜져 있고 같은 와이파이인지 확인하세요."
        else -> "태블릿에 연결하지 못했습니다."
    }

    // ───────── 태블릿: 휴대폰에 넘길 요청 보관함 ─────────

    private val inbox = LinkedBlockingQueue<JSONObject>()
    @Volatile var phoneSeen = 0L

    fun phoneOnline() = System.currentTimeMillis() - phoneSeen < 70_000L

    /** /call, /sms 요청 처리 (PC·휴대폰·태블릿 화면에서 온 것). 반환: HTTP 상태 코드 */
    fun handle(ctx: Context, action: String, plate: String?, phone0: String, info0: String = ""): Int {
        var phone = phone0
        var info = info0
        // 태블릿에서 직접 찍은 정비 사진이 있으면: 휴대폰이 태블릿에서 사진을 받아 가서 보냄 (카호스·PC 필요 없음)
        if (action == "photo" && plate != null && !Prefs(ctx).forward && phoneOnline()) {
            val shots = LocalPhotos.list(ctx, plate)
            if (shots.isNotEmpty()) {
                val mobile = phone.ifBlank { PhotoCache.get(plate)?.optString("mobile")?.filter(Char::isDigit).orEmpty() }
                val names = JSONArray().apply { shots.forEach { put(it.name) } }
                inbox.offer(JSONObject().put("action", "photo").put("plate", plate).put("phone", mobile)
                    .put("info", JSONObject().put("mobile", mobile).put("hubShots", names).toString())
                    .put("at", System.currentTimeMillis()))
                hubSay("${Plates.pretty(plate)} 태블릿에서 찍은 정비 사진 ${shots.size}장을 휴대폰으로 넘겼습니다.", false)
                return 200
            }
        }
        // 태블릿(중심 기기): PC에 카호스 목록을 새로 받아 오라고 시킨 뒤 최신 사진으로 휴대폰에 넘김
        if (action == "photo" && plate != null && !Prefs(ctx).forward && phoneOnline()) {
            photoViaPc(plate, phone, info)
            return 200
        }
        if (action == "photo" && plate != null) {
            // 사진 목록이 안 왔으면 태블릿 보관함(PC 카호스 화면에서 받은 것)에서
            val given = info.trim()
            val obj = when {
                given.startsWith("[") -> org.json.JSONObject().put("photos", PhotoCache.clean(org.json.JSONArray(given)))
                given.startsWith("{") -> org.json.JSONObject(given)
                else -> PhotoCache.get(plate)
            }
            if (obj != null) {
                if (phone.isBlank()) phone = obj.optString("mobile").filter(Char::isDigit)
                info = obj.toString()
            }
        }
        val job = JSONObject().put("action", action).put("plate", plate ?: "").put("phone", phone).put("info", info)
        // 담당 휴대폰이 연결돼 있으면 항상 그쪽으로 (LTE 태블릿이어도 태블릿에서 걸지 않음)
        if (!Prefs(ctx).forward && phoneOnline()) {
            inbox.offer(job.put("at", System.currentTimeMillis()))
            return 200
        }
        if (isPhone(ctx)) {
            doHere(ctx, action, plate, phone, info)
            return 200
        }
        if (!phoneOnline()) return 409
        inbox.offer(job.put("at", System.currentTimeMillis()))
        return 200
    }

    private fun doHere(ctx: Context, action: String, plate: String?, phone: String, info: String) {
        when (action) {
            "call" -> callHere(ctx, plate, phone, info, pressedHere = false)
            "sms" -> openSms(ctx, plate ?: "", phone, info, pressedHere = false)
            "save" -> if (!plate.isNullOrBlank()) saveHere(ctx, plate, phone, info)
            "lookup" -> if (!plate.isNullOrBlank()) lookupHere(ctx, plate, info)
            "photo" -> if (!plate.isNullOrBlank()) {
                val hub = try { JSONObject(info).optJSONArray("hubShots") } catch (_: Exception) { null }
                if (hub != null && hub.length() > 0) fetchHubShots(ctx, plate, phone, info, hub)
                else PhotoMms.send(ctx, plate, phone.ifBlank { null }, info)
            }
            "status" -> Status.post(info, false)
            "alert" -> Guard.notifyHere(ctx, info)
            "missed" -> missedHere(ctx)
        }
    }

    // ───────── 태블릿 ↔ PC: '카호스 목록 새로 받아 와' 요청 ─────────

    private val pcInbox = LinkedBlockingQueue<JSONObject>()
    @Volatile var pcSeen = 0L
    fun pcOnline() = System.currentTimeMillis() - pcSeen < 70_000L

    /** PC 확장이 /pcinbox로 물어보면 최대 25초 기다렸다가 요청을 넘김 */
    fun takePcInbox(): JSONArray {
        pcSeen = System.currentTimeMillis()
        val out = JSONArray()
        val first = pcInbox.poll(25, TimeUnit.SECONDS)
        pcSeen = System.currentTimeMillis()
        val list = mutableListOf<JSONObject>()
        if (first != null) list.add(first)
        pcInbox.drainTo(list)
        for (j in list) if (System.currentTimeMillis() - j.optLong("at") < 30_000L) out.put(j)
        return out
    }

    private fun photoViaPc(plate: String, phone0: String, given: String) {
        thread(name = "photo-pc") {
            val t0 = System.currentTimeMillis()
            var why = ""
            if (pcOnline()) {
                pcInbox.offer(JSONObject().put("action", "refresh").put("plate", plate).put("at", t0))
                hubSay("${Plates.pretty(plate)} PC에서 카호스 최신 사진 확인 중…", true)
                if (!PhotoCache.waitNewer(plate, t0, 30_000L)) {
                    why = "PC가 카호스 목록을 30초 안에 받아 오지 못했습니다. PC 크롬의 카호스 로그인을 확인하세요."
                    hubSay(why, false)
                }
            } else {
                why = "PC 크롬에 카호스 탭이 열려 있지 않습니다 (또는 확장 업데이트 후 카호스 탭을 새로고침하지 않음)."
            }
            val obj = PhotoCache.get(plate) ?: given.trim().let {
                when {
                    it.startsWith("[") -> JSONObject().put("photos", PhotoCache.clean(JSONArray(it)))
                    it.startsWith("{") -> JSONObject(it)
                    else -> null
                }
            }
            // 사진 문자는 카호스 고객 번호(숫자)로 보냄 — 연락처 이름과는 상관없음
            val phone = obj?.optString("mobile")?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() } ?: phone0
            inbox.offer(JSONObject().put("action", "photo").put("plate", plate).put("phone", phone)
                .put("info", (obj ?: JSONObject().put("error", why.ifEmpty { "PC에서 받은 사진 목록이 없습니다." })).toString())
                .put("at", System.currentTimeMillis()))
            hubSay("${Plates.pretty(plate)} 정비 사진 문자를 휴대폰으로 넘겼습니다.", false)
        }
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
                            doHere(app, j.optString("action"), j.optString("plate").ifBlank { null },
                                j.optString("phone"), j.optString("info"))
                        }
                    } else Thread.sleep(5000)
                    c.disconnect()
                } catch (_: Exception) {
                    Thread.sleep(3000)
                }
            }
        }
    }

    /** 휴대폰: 태블릿에서 찍은 정비 사진을 받아 와 이 휴대폰 보관함에 넣고 보냄 (받은 사진은 태블릿에서 지움) */
    private fun fetchHubShots(ctx: Context, plate: String, phone: String, info: String, names: JSONArray) {
        val app = ctx.applicationContext
        thread(name = "hub-shots") {
            val p = Prefs(app)
            val code = java.net.URLEncoder.encode(p.forwardCode, "UTF-8")
            val pl = java.net.URLEncoder.encode(plate, "UTF-8")
            val got = ArrayList<String>()
            relayStatus(app, "${Plates.pretty(plate)} 태블릿 사진 ${names.length()}장 받는 중…")
            for (i in 0 until names.length()) {
                val name = names.optString(i)
                try {
                    val c = URL(base(p.forwardHost) + "/shot?code=$code&plate=$pl&name=" + java.net.URLEncoder.encode(name, "UTF-8"))
                        .openConnection() as HttpURLConnection
                    c.connectTimeout = 5000; c.readTimeout = 30_000
                    if (c.responseCode == 200) {
                        val bytes = c.inputStream.use { it.readBytes() }
                        if (bytes.isNotEmpty()) {
                            LocalPhotos.newFile(app, plate).writeBytes(bytes)
                            got.add(name)
                            Thread.sleep(2)
                        }
                    }
                    c.disconnect()
                } catch (_: Exception) {}
            }
            if (got.isEmpty()) {
                val msg = "${Plates.pretty(plate)} 태블릿에서 사진을 받지 못했습니다. 같은 와이파이인지 확인하고 다시 눌러 주세요."
                Status.post(msg, false); relayStatus(app, msg)
                return@thread
            }
            // 받아 온 사진은 태블릿에서 지움 (두 번 안 나가게). 이제 이 휴대폰 보관함에 있으니 실패해도 다시 누르면 됨
            post(p.forwardHost, "/shotsdone", JSONObject().put("code", p.forwardCode).put("plate", plate)
                .put("names", JSONArray().apply { got.forEach { put(it) } })) {}
            PhotoMms.send(app, plate, phone.ifBlank { null }, info)
        }
    }

    // ───────── 휴대폰에서 실제로 전화·문자 ─────────

    /** 번호가 비어 있으면 '휴대폰 연락처에서 차번호로 찾기' */
    private fun who(plate: String?, phone: String) =
        if (phone.isNotBlank()) Phones.pretty(phone) else "${Plates.pretty(plate)} (연락처에서 찾음)"

    private fun saveHere(ctx: Context, plate: String, phone: String, info: String) {
        if (!helperInstalled(ctx)) return
        ctx.sendBroadcast(
            Intent(HELPER_SAVE).setPackage(HELPER_PKG).putExtra("phone", phone).putExtra("plate", plate).putExtra("info", info)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
            "kr.sy.announcer.permission.CALL"
        )
    }

    private fun callHere(ctx: Context, plate: String?, phone: String, info: String, pressedHere: Boolean) {
        if (helperInstalled(ctx)) {
            ctx.sendBroadcast(
                Intent(HELPER_ACTION).setPackage(HELPER_PKG).putExtra("phone", phone).putExtra("plate", plate ?: "").putExtra("info", info)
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

    private fun openSms(ctx: Context, plate: String, phone: String, info: String, pressedHere: Boolean) {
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
                Intent(HELPER_SMS).setPackage(HELPER_PKG).putExtra("phone", phone).putExtra("plate", plate).putExtra("text", text).putExtra("info", info)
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
