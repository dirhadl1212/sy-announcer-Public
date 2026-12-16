package kr.sy.announcer.reader

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import org.robolectric.Shadows.shadowOf

/**
 * 가짜 카호스: 기록된(또는 테스트에서 만든) 화면 JSON(Snap 형식)을 접근성 칸으로 다시 만들어 보여 주고,
 * 입고 자동화가 누르거나 글을 넣으면 정해 둔 규칙대로 다음 화면으로 넘어감.
 *
 * 규칙에 없는 누르기는 아무 일도 일어나지 않음 → 자동화가 기다리다 '멈춤' → 테스트 실패로 드러남.
 * 시간은 가짜 시계 (기다리기가 실제로 걸리지 않음).
 */
class FakeCarhos(private val screens: List<JSONObject>, start: Int = 0, val pkg: String = "com.carhos.app") : Device {

    /** from 화면(null=어느 화면이든)에서 act 동작을 on 칸에 하면 to 화면으로. text 가 있으면 넣은 글이 그것과 같을 때만 */
    data class Rule(val from: Int?, val act: String, val on: String, val to: Int, val text: String? = null, val once: Boolean = false)

    val rules = ArrayList<Rule>()
    private val used = HashSet<Rule>()
    /** 일어난 일 (실패하면 이걸 보면 어디서 막혔는지 앎) */
    val log = ArrayList<String>()
    var current = start; private set
    private val history = ArrayList<Int>()
    private var tree: AccessibilityNodeInfo? = null
    private var clock = 1_000_000L
    private var clipboard = ""

    fun rule(from: Int?, act: String, on: String, to: Int, text: String? = null, once: Boolean = false) =
        apply { rules.add(Rule(from, act, on, to, text, once)) }

    // ── Device ──
    override fun root(): AccessibilityNodeInfo? {
        if (tree == null) tree = build(screens[current].optJSONObject("root") ?: JSONObject(), null)
        return AccessibilityNodeInfo.obtain(tree)
    }
    override fun now() = clock
    override fun sleep(ms: Long) { clock += ms }
    override fun clip(text: String) { clipboard = text }
    override fun launch(pkg: String, launcher: String?): Boolean { event("launch", "", null, null); return true }
    override fun back() {
        if (!event("back", "", null, null) && history.isNotEmpty()) go(history.removeAt(history.size - 1), push = false)
    }
    override fun tap(x: Float, y: Float, ms: Long) {
        val hit = deepestAt(tree ?: return, x.toInt(), y.toInt())
        log.add("손가락 톡 ($x,$y) → ${hit?.let { Snap.label(it) }}")
        if (hit != null) onAction(hit, AccessibilityNodeInfo.ACTION_CLICK, null)
    }

    // ── 동작 처리 ──
    private fun go(to: Int, push: Boolean = true) {
        if (to == current) return
        if (push) history.add(current)
        current = to; tree = null
        log.add("  → 화면 $to ${title(to)}")
    }

    /** 규칙 찾아 화면 넘기기. 규칙이 있었으면 true */
    private fun event(act: String, on: String, text: String?, node: AccessibilityNodeInfo?): Boolean {
        log.add("[화면 $current] $act '$on'" + (text?.let { " ← '$it'" } ?: ""))
        val r = rules.firstOrNull { r ->
            (r.from == null || r.from == current) && r.act == act && (r.on == on || r.on == "*") &&
                (r.text == null || r.text == text) && !(r.once && r in used)
        } ?: return false
        used.add(r)
        go(r.to)
        return true
    }

    private fun onAction(n: AccessibilityNodeInfo, action: Int, args: android.os.Bundle?): Boolean {
        val act = Snap.actionName(action)
        if (act == "focus" || act == "clearfocus" || act == "select") return true
        val text = when (act) {
            "settext" -> Snap.setTextArgs(args).orEmpty()
            "paste" -> clipboard
            else -> null
        }
        if (text != null) {
            // 글 넣기: 그 칸 글을 바꾸고, 규칙이 있으면 화면도 넘김 (예: 검색 결과)
            n.text = text
            if (android.os.Build.VERSION.SDK_INT >= 26) n.isShowingHintText = false
        }
        val label = Snap.label(n)
        val moved = event(if (act == "paste") "settext" else act, label, text, n)
        if (!moved && act == "click" && !n.isEditable) log.add("  ✕ 규칙 없음: 아무 일도 안 일어남")
        return true
    }

    private fun title(i: Int) = screens.getOrNull(i)?.optString("name").orEmpty()

    // ── JSON → 접근성 칸 ──
    private fun build(o: JSONObject, parent: AccessibilityNodeInfo?): AccessibilityNodeInfo {
        val n = AccessibilityNodeInfo.obtain()
        n.packageName = pkg
        n.className = "android.widget." + o.optString("c", "View")
        if (o.has("id")) n.viewIdResourceName = "$pkg:id/" + o.getString("id")
        if (o.has("t")) n.text = o.getString("t")
        if (o.has("d")) n.contentDescription = o.getString("d")
        if (o.has("h")) n.hintText = o.getString("h")
        val b = o.optJSONArray("b") ?: JSONArray("[0,0,0,0]")
        n.setBoundsInScreen(Rect(b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3)))
        n.isVisibleToUser = true
        n.isEnabled = true
        val f = o.optString("f")
        n.isEditable = 'e' in f
        n.isFocusable = 'e' in f || 'k' in f
        n.isClickable = 'k' in f
        n.isScrollable = 's' in f
        n.isShowingHintText = 'H' in f
        n.isSelected = 'S' in f
        if ('C' in f) { n.isCheckable = true; n.isChecked = true }
        shadowOf(n).setOnPerformActionListener { action, args -> onAction(n, action, args) }
        val kids = o.optJSONArray("n")
        if (kids != null) for (i in 0 until kids.length()) shadowOf(n).addChild(build(kids.getJSONObject(i), n))
        return n
    }

    private fun deepestAt(n: AccessibilityNodeInfo, x: Int, y: Int): AccessibilityNodeInfo? {
        val b = Rect(); n.getBoundsInScreen(b)
        if (!b.contains(x, y)) return null
        for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { c -> deepestAt(c, x, y)?.let { return it } }
        return n
    }

    companion object {
        /** 기록 파일(입고 기록)에서 가짜 카호스 만들기: 기록된 순서대로 '이 화면에서 이걸 하면 다음 화면' 규칙 */
        fun fromTrace(trace: JSONObject): FakeCarhos {
            val sc = trace.getJSONArray("screens")
            val screens = (0 until sc.length()).map { sc.getJSONObject(it) }
            val steps = trace.getJSONArray("steps")
            val firstScreen = if (steps.length() > 0) steps.getJSONObject(0).optInt("screen", 0) else 0
            val fake = FakeCarhos(screens, firstScreen.coerceAtLeast(0), trace.optJSONObject("input")?.optString("pkg")?.ifEmpty { null } ?: "com.carhos.app")
            for (i in 0 until steps.length()) {
                val s = steps.getJSONObject(i)
                val act = s.getString("act")
                if (act == "focus" || act == "clearfocus" || act == "select") continue
                val to = if (i + 1 < steps.length()) steps.getJSONObject(i + 1).optInt("screen") else trace.optInt("lastScreen", s.optInt("screen"))
                val on = when (act) { "launch", "back", "tap" -> ""; else -> s.optString("on") }
                if (act == "tap") {
                    // 손가락 톡 = 그 자리에 있는 칸 누르기
                    val at = s.optJSONArray("at") ?: continue
                    val hit = jsonAt(screens.getOrNull(s.optInt("screen"))?.optJSONObject("root") ?: continue, at.getInt(0), at.getInt(1)) ?: continue
                    fake.rule(s.optInt("screen"), "click", jsonLabel(hit), to, once = true)
                    continue
                }
                fake.rule(s.optInt("screen"), if (act == "paste") "settext" else act, on, to,
                    if (act == "settext") s.optString("text").ifEmpty { null } else null, once = true)
            }
            return fake
        }

        private fun jsonAt(o: JSONObject, x: Int, y: Int): JSONObject? {
            val b = o.optJSONArray("b") ?: return null
            if (x < b.getInt(0) || x >= b.getInt(2) || y < b.getInt(1) || y >= b.getInt(3)) return null
            val kids = o.optJSONArray("n")
            if (kids != null) for (i in kids.length() - 1 downTo 0) jsonAt(kids.getJSONObject(i), x, y)?.let { return it }
            return o
        }

        /** Snap.label 과 같은 이름표 (JSON 칸) */
        fun jsonLabel(o: JSONObject): String {
            val t = o.optString("t").trim(); val d = o.optString("d").trim()
            val h = o.optString("h").trim(); val id = o.optString("id")
            return when {
                'e' in o.optString("f") -> "입력칸(" + listOf(h, d, id).firstOrNull { it.isNotEmpty() }.orEmpty() + ")"
                t.isNotEmpty() -> t.take(40)
                d.isNotEmpty() -> d.take(40)
                id.isNotEmpty() -> "#$id"
                else -> o.optString("c", "View")
            }
        }
    }
}
