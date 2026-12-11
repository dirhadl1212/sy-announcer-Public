package kr.sy.announcer

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 카호스 앱 화면에서 차번호를 읽고 플로팅 창을 띄우는 서비스.
 * (안드로이드 "접근성" 권한으로 동작)
 */
class PlateService : AccessibilityService() {

    data class Detect(val plate: String?, val candidates: List<String>, val source: String)

    /** 화면에 보인 순서대로 차번호(P)와 전화번호(T) */
    private data class Tok(val isPlate: Boolean, val v: String, val sel: Boolean)

    companion object {
        @Volatile var connected = false
        private val IGNORE = setOf("com.android.systemui", "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin")
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var overlay: Overlay? = null
    private var pending = false

    private var auto = Detect(null, emptyList(), "none")
    private var heldPlate: String? = null
    private var manualPlate: String? = null
    var lockUntil = 0L

    val currentPlate: String? get() = manualPlate ?: auto.plate ?: heldPlate
    private var toks: List<Tok> = emptyList()
    private var phoneFor = HashMap<String, String>() // 차번호 → 마지막으로 확인된 전화번호
    private var screen = "" // 지금 화면 글 전체 (띄어쓰기는 한 칸으로) — 차 이름 찾기용

    /** 차번호 주변 글 (연락처 이름에 쓸 차 이름을 도우미가 여기서 찾음) */
    fun snippet(p: String): String {
        // 차번호가 화면 여러 곳에 나올 수 있으므로 나온 곳마다 주변 글을 모음
        val re = Regex(p.toCharArray().joinToString("\\s?") { Regex.escape(it.toString()) })
        return re.findAll(screen).take(6).joinToString(" | ") { m ->
            screen.substring(maxOf(0, m.range.first - 200), minOf(screen.length, m.range.last + 1 + 200))
        }.take(2800)
    }

    /** 차번호 바로 뒤(없으면 앞)에 붙어 나온 번호만 — 자동 저장은 이렇게 확실할 때만 */
    private val adjacentPhone: String?
        get() = currentPlate?.let { afterPlate(it) }

    /**
     * 차번호 바로 뒤(다음 차번호 나오기 전)에 나온 번호. 차번호가 여러 곳에 나오면 나온 곳마다 봄.
     * 앞쪽 번호는 보지 않음 — 카호스 목록에서는 윗줄 다른 고객 번호라서.
     */
    private fun afterPlate(p: String): String? {
        for (i in toks.indices) {
            if (!(toks[i].isPlate && toks[i].v == p)) continue
            toks.drop(i + 1).takeWhile { !(it.isPlate && it.v != p) }.firstOrNull { !it.isPlate }?.let { return it.v }
        }
        return null
    }

    /** 지금 차량의 고객 전화번호: 같은 화면에서 그 차번호 바로 뒤(없으면 앞)에 나온 번호 */
    val currentPhone: String?
        get() {
            val p = currentPlate ?: return null
            val phones = toks.filter { !it.isPlate }.map { it.v }.distinct()
            val found = when {
                toks.any { it.isPlate && it.v == p } -> afterPlate(p)
                toks.count { it.isPlate } == 0 && phones.size == 1 -> phones.first()
                else -> null
            } ?: toks.filter { !it.isPlate && it.sel }.map { it.v }.distinct().singleOrNull()
            if (found != null) phoneFor[p] = found
            // 화면에 없으면 휴대폰 연락처에서 찾은 번호
            return found ?: phoneFor[p] ?: Contact.foundFor(p)?.phone
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = true
        prefs = Prefs(this)
        overlay = Overlay(this, prefs)
        AnnounceService.start(this)
        Contact.onFoundListener = { handler.post { render() } }
        AccessKeeper.cancel(this)
        scan()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (pending) return
        pending = true
        handler.postDelayed({ pending = false; scan() }, 300)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        connected = false
        Contact.onFoundListener = null
        overlay?.remove()
        overlay = null
        super.onDestroy()
    }

    fun chooseManual(p: String) {
        manualPlate = p
        render()
    }

    fun backToAuto() {
        manualPlate = null
        render()
    }

    private fun scan() {
        val ov = overlay ?: return
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg in IGNORE) return
        if (pkg == packageName) { ov.hide(); return }

        val all = LinkedHashSet<String>()
        val sel = LinkedHashSet<String>()
        val seq = ArrayList<Tok>()
        val text = StringBuilder()
        walk(root, false, all, sel, seq, intArrayOf(0), 0, text)
        if (seq.isNotEmpty()) { toks = seq; screen = text.toString().replace(Regex("\\s+"), " ") }

        if (all.isNotEmpty() && prefs.targetPkg != pkg) {
            // 차번호가 처음 보인 앱(카호스)을 기억해 그 앱에서만 창을 띄움
            if (prefs.targetPkg == null || prefs.allApps) prefs.targetPkg = pkg
        }
        val show = prefs.allApps || pkg == prefs.targetPkg || all.isNotEmpty()
        if (!show) { ov.hide(); return }
        ov.show()

        if (System.currentTimeMillis() < lockUntil || Status.speaking) { render(); return }

        val next = when {
            sel.size == 1 -> Detect(sel.first(), if (all.size > 1) all.take(12) else emptyList(), "selected")
            all.size == 1 -> Detect(all.first(), emptyList(), "single")
            all.isEmpty() -> Detect(null, emptyList(), "none")
            else -> Detect(null, all.take(12), "many")
        }
        if (next != auto) {
            // 카호스에서 "다른 차량"을 새로 골랐을 때만 바뀜. 잠깐 안 보이는 정도로는 유지
            if (next.plate != null && next.plate != heldPlate) {
                heldPlate = next.plate
                manualPlate = null
            }
            auto = next
        }
        render()
    }

    private fun walk(
        n: AccessibilityNodeInfo, inSel: Boolean,
        all: MutableSet<String>, sel: MutableSet<String>, seq: MutableList<Tok>, count: IntArray, depth: Int,
        text: StringBuilder
    ) {
        if (count[0]++ > 4000 || depth > 80) return
        if (!n.isVisibleToUser) return
        val s = inSel || n.isSelected || n.isChecked
        val texts = listOfNotNull(n.text, n.contentDescription)
        for (t in texts) {
            if (text.length < 200_000) text.append(t).append('\n')
            val ps = Plates.find(t)
            all.addAll(ps)
            if (s) sel.addAll(ps)
            // 차번호와 전화번호를 글 안에 나온 순서대로 기록
            val marks = Plates.findAt(t).map { it.first to Tok(true, it.second, s) } +
                Phones.findAt(t).map { it.first to Tok(false, it.second, s) }
            seq.addAll(marks.sortedBy { it.first }.map { it.second })
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            walk(c, s, all, sel, seq, count, depth + 1, text)
        }
    }

    private fun render() {
        val p = currentPlate
        val src = when {
            manualPlate != null -> "직접 고른 번호입니다."
            auto.plate == null && heldPlate != null -> "마지막으로 선택한 차량을 유지하고 있습니다."
            auto.source == "selected" -> "선택된 차량에서 자동 인식"
            auto.source == "single" -> "화면에서 자동 인식"
            auto.source == "many" -> "차량이 여러 대 보입니다. 방송할 차량을 누르세요."
            else -> "화면에서 차번호를 찾지 못했습니다."
        }
        val ph = currentPhone
        overlay?.update(p, src, auto.candidates, manualPlate != null, ph)
        scheduleSave(p)
        // 화면에 번호가 없으면 휴대폰 연락처에서 찾아서 표시
        if (p != null && ph == null) Contact.lookup(this, p, snippet(p))
    }

    // 같은 차량·번호가 3초 동안 그대로 보이면 휴대폰 연락처에 자동 저장 (잠깐 스친 화면은 저장 안 함)
    private var saveKey: String? = null
    private fun scheduleSave(p: String?) {
        val ph = adjacentPhone
        val key = if (p != null && ph != null && ph.startsWith("01")) "$p/$ph" else null
        if (key == saveKey) return
        saveKey = key
        if (key == null) return
        handler.postDelayed({
            if (saveKey == key && currentPlate == p && adjacentPhone == ph) Contact.save(this, p!!, ph!!, snippet(p))
        }, 3000)
    }

    // 화면에 전화번호가 없으면 빈 번호로 보냄 → 휴대폰 연락처에서 차번호로 찾음
    fun callCustomer() {
        val p = currentPlate ?: return Status.post("차번호가 없습니다.", false)
        Contact.call(this, p, currentPhone ?: "", snippet(p))
    }

    fun smsCustomer() {
        val p = currentPlate ?: return Status.post("차번호가 없습니다.", false)
        Contact.sms(this, p, currentPhone ?: "", snippet(p))
    }

    /** 카호스에 등록된 정비 사진을 고객에게 사진 문자로 (어느 기기에서 눌러도 휴대폰에서 발송) */
    fun photoCustomer() {
        val p = currentPlate ?: return Status.post("차번호가 없습니다.", false)
        Contact.photo(this, p, currentPhone ?: "")
    }

    /** 플로팅 창 버튼에서 호출 */
    fun announce(kind: String) {
        val p = currentPlate
        if (p == null) {
            Status.post("차번호가 없습니다. 카호스에서 차량을 선택하세요.", false)
            return
        }
        lockUntil = System.currentTimeMillis() + 3000
        if (prefs.forward && !Contact.isSelf(prefs.forwardHost)) Remote.send(this, kind, p)
        else {
            AnnounceService.start(this)
            Announcer.get(this).enqueue(kind, p, "이 기기")
        }
    }
}
