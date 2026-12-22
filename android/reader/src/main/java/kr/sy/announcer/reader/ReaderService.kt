package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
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
        private val SCREEN = Uri.parse("content://kr.sy.announcer.screen")
        private val IGNORE = setOf("com.android.systemui", "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin")
        // 카호스 차량정보 탭의 잠긴 제원 라벨 (왼쪽 컬럼). 값은 오른쪽 가리개 뒤.
        private val SPEC_LABELS = listOf("등록연월일", "엔진", "엔진오일", "미션", "미션오일", "구동방식", "색상")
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
            if (pkg.isEmpty() || (plate.isEmpty() && i.getStringExtra("phone").isNullOrEmpty() && i.getStringExtra("fallback").isNullOrEmpty())) return
            Intake(this@ReaderService, pkg, plate, i.getStringExtra("phone").orEmpty(), i.getStringExtra("km").orEmpty(), i.getStringExtra("launcher"), i.getStringExtra("fallback"), i.getBooleanExtra("update", false),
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
        if (want.isEmpty() && !pkg.contains("carhos", true)) return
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
        if (!Intake.running) try { record(root, pkg) } catch (_: Exception) {}
        val texts = ArrayList<String>()
        val sel = ArrayList<Boolean>()
        walk(root, false, texts, sel, intArrayOf(0), 0)
        // 카호스가 유료로 잠근 '차량 제원' 칸 — 가리개 박스 위치 + 각 제원 라벨 줄 위치를 매니저로 보냄.
        // 매니저는 PC와 똑같이: 라벨은 그대로 두고, 각 라벨 줄 높이에 맞춰 값 칸(가리개 박스)에 값을 겹침.
        val spec = try { specInfo(root) } catch (_: Exception) { null }
        val sig = (pkg + texts.joinToString("\u0001") + sel.joinToString("") +
            (spec?.box?.joinToString(",") ?: "") + (spec?.labels?.joinToString(",") ?: "") + (spec?.bounds?.joinToString(",") ?: "")).hashCode()
        val now = System.currentTimeMillis()
        // 같은 화면이면 다시 보내지 않음 (단, 10초에 한 번은 살아 있다고 알림)
        if (sig == lastSig && now - lastSent < 10_000) return
        lastSig = sig; lastSent = now
        tell("screen", pkg, Bundle().apply {
            putStringArrayList("texts", texts)
            putBooleanArray("sel", sel.toBooleanArray())
            spec?.let {
                putIntArray("specBox", it.box)
                putStringArrayList("specLabels", it.labels)
                putIntArray("specLabelBounds", it.bounds.toIntArray())
            }
        })
    }

    private class SpecInfo(val box: IntArray, val labels: ArrayList<String>, val bounds: ArrayList<Int>)

    /** 잠긴 제원 칸: 가리개 박스(값 칸 영역)와, 각 제원 라벨(엔진/엔진오일/…)의 화면 위 줄 위치. 없으면 null. */
    private fun specInfo(root: AccessibilityNodeInfo): SpecInfo? {
        val lock = findNode(root, "구독하면", intArrayOf(0)) ?: return null
        val sw = resources.displayMetrics.widthPixels
        val best = Rect(); lock.getBoundsInScreen(best)
        var up: AccessibilityNodeInfo? = lock
        // 글자 노드에서 위로 올라가며 값 칸을 덮는 큰 가리개 박스를 찾음
        for (k in 0 until 6) {
            val p = up?.parent ?: break
            val r = Rect(); p.getBoundsInScreen(r)
            if (r.width() > sw * 0.3 && r.height() >= best.height()) best.set(r)
            up = p
        }
        if (best.width() <= 0 || best.height() <= 0) return null
        // 각 제원 라벨의 줄 위치 (top,bottom 쌍)
        val labels = ArrayList<String>(); val bounds = ArrayList<Int>()
        for (L in SPEC_LABELS) {
            val n = findExact(root, L, intArrayOf(0)) ?: continue
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.height() in 1..200) { labels.add(L); bounds.add(r.top); bounds.add(r.bottom) }
        }
        return SpecInfo(intArrayOf(best.left, best.top, best.right, best.bottom), labels, bounds)
    }

    /** 글자에 substr 를 포함하는, 화면에 보이는 첫 노드 (DFS) */
    private fun findNode(n: AccessibilityNodeInfo, substr: String, count: IntArray): AccessibilityNodeInfo? {
        if (count[0]++ > 4000) return null
        if (n.isVisibleToUser) {
            val t = (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")
            if (t.contains(substr)) return n
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            findNode(c, substr, count)?.let { return it }
        }
        return null
    }

    /** 글자가 정확히 label 인(공백 무시), 화면에 보이는 첫 노드 */
    private fun findExact(n: AccessibilityNodeInfo, label: String, count: IntArray): AccessibilityNodeInfo? {
        if (count[0]++ > 4000) return null
        if (n.isVisibleToUser) {
            val t = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
            if (t == label) return n
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            findExact(c, label, count)?.let { return it }
        }
        return null
    }

    private fun walk(n: AccessibilityNodeInfo, inSel: Boolean, texts: MutableList<String>, sel: MutableList<Boolean>, count: IntArray, depth: Int) {
        if (count[0]++ > 4000 || depth > 80) return
        if (!n.isVisibleToUser) return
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
