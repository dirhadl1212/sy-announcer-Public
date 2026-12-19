package kr.sy.announcer

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper

/**
 * 카호스 앱 화면에서 차번호를 찾고 플로팅 창을 띄움.
 * 화면 글자는 따로 설치한 '성열카 차번호 인식' 앱(접근성)이 넘겨 줌 → ScreenProvider → onScreen().
 * (접근성을 이 앱에서 떼어 낸 이유: 이 앱을 업데이트해도 차번호 인식이 꺼지지 않게)
 */
class PlateService private constructor(base: Context) : ContextWrapper(base) {

    data class Detect(val plate: String?, val candidates: List<String>, val source: String)

    /** 화면에 보인 순서대로 차번호(P)와 전화번호(T) */
    private data class Tok(val isPlate: Boolean, val v: String, val sel: Boolean)

    companion object {
        @Volatile var connected = false
        private val IGNORE = setOf("com.android.systemui", "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin")
        const val READER_PKG = "kr.sy.announcer.reader"
        @Volatile private var inst: PlateService? = null
        fun get(ctx: Context): PlateService =
            inst ?: synchronized(this) {
                // 화면 글자는 다른 스레드에서 들어오므로 플로팅 창은 화면 스레드에서 만듦
                inst ?: PlateService(ctx.applicationContext).also { ps -> ps.handler.post { ps.start() }; inst = ps }
            }
        fun peek(): PlateService? = inst
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var overlay: Overlay? = null

    private var auto = Detect(null, emptyList(), "none")
    private var heldPlate: String? = null
    private var manualPlate: String? = null
    var lockUntil = 0L

    val currentPlate: String? get() = manualPlate ?: auto.plate ?: heldPlate
    private var toks: List<Tok> = emptyList()
    private var phoneFor = HashMap<String, String>() // 차번호 → 마지막으로 확인된 전화번호
    private var screen = "" // 지금 화면 글 전체 (띄어쓰기는 한 칸으로) — 차 이름 찾기용

    /** 차번호 주변 글 (연락처 이름에 쓸 차 이름을 도우미가 여기서 찾음) */
    private val pastSnippet = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun snippet(p: String): String {
        // 차번호가 화면 여러 곳에 나올 수 있으므로 나온 곳마다 주변 글을 모음
        val re = Regex(p.toCharArray().joinToString("\\s?") { Regex.escape(it.toString()) })
        val cur = re.findAll(screen).take(6).joinToString(" | ") { m ->
            screen.substring(maxOf(0, m.range.first - 200), minOf(screen.length, m.range.last + 1 + 200))
        }.take(2000)
        // 고객 등록 화면처럼 차 이름이 안 보이는 화면이면, 전에 본 그 차 화면(차 이름 있는 곳) 글을 붙여 씀
        val before = pastSnippet[p].orEmpty()
        if (Regex("현대|기아|쉐보레|르노|쌍용|KG|제네시스|디젤|가솔린|LPG|하이브리드|전기").containsMatchIn(cur)) pastSnippet[p] = cur
        return (if (before.isNotEmpty() && before != cur) "$cur | $before" else cur).take(3600)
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

    private fun start() {
        prefs = Prefs(this)
        overlay = Overlay(this, prefs)
        AnnounceService.start(this)
        Contact.onFoundListener = { handler.post { render() } }
    }

    /** 차번호 인식 앱이 켜짐/꺼짐을 알려 옴 */
    fun onReader(on: Boolean) = handler.post {
        connected = on
        if (on) AccessKeeper.cancel(this) else overlay?.hide()
    }

    /** 차번호 인식 앱이 넘겨 준 지금 화면 (글자들, 각 글자가 '선택된 칸' 안인지, 카호스 잠금 제원칸 위치·라벨 줄 위치) */
    fun onScreen(
        pkg: String, texts: List<String>, sel: BooleanArray,
        specBox: IntArray? = null, specLabels: List<String>? = null, specLabelBounds: IntArray? = null
    ) = handler.post {
        connected = true
        AccessKeeper.cancel(this)
        scan(pkg, texts, sel, specBox, specLabels, specLabelBounds)
    }

    fun chooseManual(p: String) {
        manualPlate = p
        render()
    }

    fun backToAuto() {
        manualPlate = null
        render()
    }

    /** 문자·전화·연락처·메신저 같은 앱 화면은 절대 읽지 않음 (남의 번호를 고객 번호로 착각하지 않게) */
    private val NEVER_READ = listOf("messag", "mms", "dialer", "contacts", "incallui", "telecom", "kakao", "launcher", "gallery", "camera")

    /** 휴대폰·태블릿에 설치된 카호스 앱 (이름에 '카호스'가 들어간 앱) */
    val carhosPkg: String? by lazy {
        try {
            val i = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            packageManager.queryIntentActivities(i, 0).firstOrNull { ri ->
                val label = ri.loadLabel(packageManager).toString()
                val pk = ri.activityInfo.packageName
                label.contains("카호스") || pk.contains("carhos", true) || pk.contains("hitchicar", true)
            }?.activityInfo?.packageName
        } catch (_: Exception) { null }
    }

    /** 이 화면이 카호스인지 (카호스 앱을 못 찾았으면 문자·전화 같은 앱만 아니면 됨) */
    private fun isCarhos(pkg: String): Boolean {
        carhosPkg?.let { return pkg == it }
        return NEVER_READ.none { pkg.contains(it, true) }
    }

    private var lastPkg = ""

    private fun scan(
        pkg: String, texts: List<String>, selFlags: BooleanArray,
        specBox: IntArray? = null, specLabels: List<String>? = null, specLabelBounds: IntArray? = null
    ) {
        val ov = overlay ?: return
        if (pkg in IGNORE) return
        lastPkg = pkg
        if (!isCarhos(pkg)) {
            // 카호스가 아닌 화면: 글자를 읽지 않음. '모든 앱 위에 띄우기'면 창만 그대로
            ov.hideSpec()
            if (prefs.allApps && pkg != packageName) ov.show() else ov.hide()
            return
        }
        if (pkg == packageName) { ov.hide(); ov.hideSpec(); return }

        val all = LinkedHashSet<String>()
        val sel = LinkedHashSet<String>()
        val seq = ArrayList<Tok>()
        val text = StringBuilder()
        texts.forEachIndexed { i, t -> take(t, selFlags.getOrElse(i) { false }, all, sel, seq, text) }
        if (seq.isNotEmpty()) { toks = seq; screen = text.toString().replace(Regex("\\s+"), " ") }

        // 카호스 앱 잠긴 제원칸: PC와 똑같이 라벨은 그대로 두고, 각 라벨 줄 높이에 맞춰 값 칸에 값을 겹침
        applySpec(ov, specBox, specLabels, specLabelBounds)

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

    /** 잠긴 제원칸에 공개 제원을 라벨 줄에 맞춰 덮어 보여 줌 (라벨은 카호스 원본 그대로) */
    private fun applySpec(ov: Overlay, box: IntArray?, labels: List<String>?, bounds: IntArray?) {
        if (box == null || labels == null || bounds == null || !prefs.showSpecs || labels.isEmpty()) { ov.hideSpec(); return }
        val spec = try { Specs.from(screen) } catch (_: Exception) { null }
        if (spec == null || spec.isBlank()) { ov.hideSpec(); return }
        // Specs 값 → 카호스 라벨 이름
        val valueFor = mapOf(
            "엔진" to spec.engine,
            "엔진오일" to spec.engineOil,
            "미션" to spec.mission,
            "미션오일" to spec.missionOil,
            "구동방식" to (spec.drive)
        )
        val values = ArrayList<String>()
        val tops = ArrayList<Int>()
        val bots = ArrayList<Int>()
        for (i in labels.indices) {
            val v = valueFor[labels[i]] ?: continue
            val ti = i * 2; val bi = i * 2 + 1
            if (bi >= bounds.size) break
            values.add(v); tops.add(bounds[ti]); bots.add(bounds[bi])
        }
        if (values.isEmpty()) { ov.hideSpec(); return }
        ov.showSpec(box, values, tops.toIntArray(), bots.toIntArray())
    }

    private fun take(
        t: String, s: Boolean,
        all: MutableSet<String>, sel: MutableSet<String>, seq: MutableList<Tok>, text: StringBuilder
    ) {
        if (text.length < 200_000) text.append(t).append('\n')
        val ps = Plates.find(t)
        all.addAll(ps)
        if (s) sel.addAll(ps)
        // 차번호와 전화번호를 글 안에 나온 순서대로 기록
        val marks = Plates.findAt(t).map { it.first to Tok(true, it.second, s) } +
            Phones.findAt(t).map { it.first to Tok(false, it.second, s) }
        seq.addAll(marks.sortedBy { it.first }.map { it.second })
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
        if (p != null && ph == null && isCarhos(lastPkg)) Contact.lookup(this, p, snippet(p))
    }

    // 같은 차량·번호가 3초 동안 그대로 보이면 휴대폰 연락처에 자동 저장 (잠깐 스친 화면은 저장 안 함)
    private var saveKey: String? = null
    private fun scheduleSave(p: String?) {
        // 연락처 자동 저장은 카호스 화면에서 본 번호만
        if (!isCarhos(lastPkg)) { saveKey = null; return }
        val ph = adjacentPhone
        val key = if (p != null && ph != null && ph.startsWith("01")) "$p/$ph" else null
        if (key == saveKey) return
        saveKey = key
        if (key == null) return
        handler.postDelayed({
            if (saveKey == key && currentPlate == p && adjacentPhone == ph && isCarhos(lastPkg)) Contact.save(this, p!!, ph!!, snippet(p))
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
