package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 화면에 보이는 글자를 순서대로 모아 성열카 매니저에 넘겨 주기만 하는 서비스.
 * 차번호 찾기·플로팅 창·방송은 모두 성열카 매니저가 함 → 이 앱은 거의 바꿀 일이 없음.
 */
class ReaderService : AccessibilityService() {
    companion object {
        private val reservations = IntakeReservations()
        private const val MANAGER = "kr.sy.announcer"
        private val SCREEN = Uri.parse("content://kr.sy.announcer.screen")
        private val IGNORE = setOf("com.android.systemui", "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private var lastSig = 0
    private var lastSent = 0L

    // 성열카 매니저 → '카호스 입고 해 줘' (같은 서명 앱만 보낼 수 있음)
    private val intakeRcv = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val pkg = i.getStringExtra("pkg").orEmpty()
            val plate = i.getStringExtra("plate").orEmpty()
            if (pkg != CARHOS_PACKAGE || (plate.isBlank() && i.getStringExtra("phone").isNullOrBlank())) {
                tell("intake", "카호스 입고 멈춤: 등록 전 중단 · 공식 카호스와 입력 정보를 확인해 주세요.", null)
                return
            }
            Intake(this@ReaderService, pkg, plate, i.getStringExtra("phone").orEmpty(), i.getStringExtra("km").orEmpty(), i.getStringExtra("launcher"), i.getStringExtra("fallback"), i.getBooleanExtra("update", false),
                reservations = reservations,
                report = { msg -> tell("intake", msg, null) },
                dump = { result, json ->
                    // 멈추면 항상, 잘 끝났으면 '화면 기록 모드'일 때만 남김
                    if (result != "ok" || recording()) sendDump("intake-$result", json)
                },
                contacts = { p, snippet ->
                    // 성열카 매니저가 휴대폰 연락처(도우미)에서 찾아 줌 (최대 10초)
                    try {
                        contentResolver.call(SCREEN, "lookup", p, Bundle().apply { putString("info", snippet) })?.getString("phone").orEmpty()
                    } catch (_: Exception) { "" }
                },
                finished = { p, ph, snippet ->
                    tell("intakeDone", p, Bundle().apply { putString("phone", ph); putString("info", snippet) })
                }).start()
        }
    }

    // 성열카 매니저 → '화면 기록 모드' 켜기/끄기 (켜 두면 카호스의 새 화면마다 구조를 기록)
    private val recordRcv = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val on = i.getBooleanExtra("on", false)
            prefs().edit().putBoolean("rec", on).putString("recPkg", i.getStringExtra("pkg").orEmpty()).apply()
            if (on) seen.clear()
        }
    }

    private fun prefs() = getSharedPreferences("reader", Context.MODE_PRIVATE)
    private fun recording() = prefs().getBoolean("rec", false)
    /** 이번에 이미 기록한 화면 모양 (차만 다른 같은 화면은 한 번만) */
    private val seen = HashSet<Int>()

    /** 기록을 압축해 매니저로 넘김 (매니저가 저장하고 GitHub에 올림) */
    private fun sendDump(kind: String, json: String) {
        val gz = Snap.gzip(json)
        if (gz.size > 900_000) return   // 너무 크면 못 넘김
        tell("dump", "$kind-${Snap.stamp()}", Bundle().apply { putByteArray("gz", gz) })
    }

    /** 화면 기록 모드: 카호스의 처음 보는 화면이면 구조 저장 */
    private fun record(root: AccessibilityNodeInfo, pkg: String) {
        if (!recording()) return
        val want = prefs().getString("recPkg", "").orEmpty()
        if (want.isNotEmpty() && pkg != want) return
        if (pkg != CARHOS_PACKAGE) return
        if (seen.size > 400) return
        val sig = try { Snap.sig(root, digitsOff = true) } catch (_: Exception) { return }
        if (!seen.add(sig)) return
        val json = org.json.JSONObject().put("v", 1).put("kind", "screen").put("reader", Intake.version)
            .put("time", Snap.stamp()).put("screens", org.json.JSONArray().put(Snap.screen(root))).toString()
        sendDump("screen", json)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val f = IntentFilter("kr.sy.announcer.reader.INTAKE")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(intakeRcv, f, "kr.sy.announcer.permission.CALL", null, Context.RECEIVER_EXPORTED)
        else registerReceiver(intakeRcv, f, "kr.sy.announcer.permission.CALL", null)
        val f2 = IntentFilter("kr.sy.announcer.reader.RECORD")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(recordRcv, f2, "kr.sy.announcer.permission.CALL", null, Context.RECEIVER_EXPORTED)
        else registerReceiver(recordRcv, f2, "kr.sy.announcer.permission.CALL", null)
        Intake.version = try {
            val pi = packageManager.getPackageInfo(packageName, 0)
            @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        } catch (_: Exception) { 0L }
        tell("hello", "", null)
        dump()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        // 플로팅 창 자체의 갱신으로 차량을 지우지 않는다.
        if (pkg == MANAGER && event?.className?.toString().orEmpty() !in setOf("$MANAGER.MainActivity", "$MANAGER.CaptureActivity")) return
        if (pending) return
        pending = true
        handler.postDelayed({ pending = false; dump() }, 300)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        try { unregisterReceiver(intakeRcv) } catch (_: Exception) {}
        try { unregisterReceiver(recordRcv) } catch (_: Exception) {}
        tell("bye", "", null)
        super.onDestroy()
    }

    private fun dump() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg in IGNORE) return
        if (pkg != CARHOS_PACKAGE) {
            // 카메라 전환과 다른 앱 전환만 구별하고 타 앱의 화면 내용은 읽지 않는다.
            lastSig = 0
            tell("screen", if (pkg == MANAGER) MANAGER else "other", Bundle())
            return
        }
        if (!Intake.running) try { record(root, pkg) } catch (_: Exception) {}
        val texts = ArrayList<String>()
        val sel = ArrayList<Boolean>()
        walk(root, false, texts, sel, intArrayOf(0), 0)
        val sig = (pkg + texts.joinToString("\u0001") + sel.joinToString("")).hashCode()
        val now = System.currentTimeMillis()
        // 같은 화면이면 다시 보내지 않음 (단, 10초에 한 번은 살아 있다고 알림)
        if (sig == lastSig && now - lastSent < 10_000) return
        lastSig = sig; lastSent = now
        tell("screen", pkg, Bundle().apply {
            putStringArrayList("texts", texts)
            putBooleanArray("sel", sel.toBooleanArray())
        })
    }

    private fun walk(n: AccessibilityNodeInfo, inSel: Boolean, texts: MutableList<String>, sel: MutableList<Boolean>, count: IntArray, depth: Int) {
        if (count[0]++ > 4000 || depth > 80) return
        if (n.packageName?.toString() != CARHOS_PACKAGE || !n.isVisibleToUser || n.isPassword) return
        val s = inSel || n.isSelected || n.isChecked
        for (t in listOfNotNull(n.text, n.contentDescription)) {
            if (t.isNotEmpty() && texts.size < 6000) { texts.add(t.toString().take(4000)); sel.add(s) }
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            walk(c, s, texts, sel, count, depth + 1)
        }
    }

    private fun tell(method: String, arg: String, extras: Bundle?) {
        try { contentResolver.call(SCREEN, method, arg, extras) } catch (_: Exception) {
            // 성열카 매니저가 아직 설치·실행 전이면 다음 화면 때 다시
            lastSig = 0
        }
    }
}
