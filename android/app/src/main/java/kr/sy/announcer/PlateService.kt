package kr.sy.announcer

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper

/** 차량 인식 결과와 관계없이 전달받은 앱 이름으로만 노출 여부를 결정한다. */
internal object CarhosVisibility {
    const val PACKAGE = "xyz.datium.hos"
    enum class Action { ENTER, REFRESH, HIDE, CAMERA, IGNORE }

    fun isCarhos(pkg: String, verified: String?) =
        pkg.isNotBlank() && (pkg == PACKAGE || pkg == verified)

    fun transition(previous: String, pkg: String, verified: String?, manager: String): Action = when {
        pkg == "com.samsung.android.honeyboard" || pkg == "com.google.android.inputmethod.latin" -> Action.IGNORE
        pkg == manager -> Action.CAMERA
        !isCarhos(pkg, verified) -> Action.HIDE
        previous == pkg -> Action.REFRESH
        else -> Action.ENTER
    }

    /** 구버전에서 차번호만 보고 기억해 둔 앱은 신뢰하지 않는다. */
    fun verifiedLegacy(pkg: String, label: String, remembered: String?): Boolean {
        val name = label.trim()
        val exact = name == "카호스" || name.equals("CARHOS", ignoreCase = true)
        val branded = name.startsWith("카호스 ") || name.startsWith("카호스(")
        val knownFamily = pkg.split('.').any { it.equals("carhos", true) || it.equals("hitchicar", true) }
        return pkg.isNotBlank() && (exact || branded && (knownFamily || pkg == remembered))
    }
}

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
        @Volatile var carhosVisible = false
            private set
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
    private var manualPlate: String? = null
    var lockUntil = 0L

    val currentPlate: String? get() = manualPlate ?: auto.plate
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
        Contact.onFoundListener = { handler.post { if (carhosVisible) render() } }
    }

    /** 차번호 인식 앱이 켜짐/꺼짐을 알려 옴 */
    fun onReader(on: Boolean) = handler.post {
        connected = on
        if (on) AccessKeeper.cancel(this) else leave("", keepVehicle = false)
    }

    /** 차번호 인식 앱이 넘겨 준 지금 화면 (글자들, 각 글자가 '선택된 칸' 안인지) */
    fun onScreen(pkg: String, texts: List<String>, sel: BooleanArray) = handler.post {
        connected = true
        AccessKeeper.cancel(this)
        scan(pkg, texts, sel)
    }

    fun onNewIntakeCompleted() {
        handler.post { overlay?.collapse() }
    }

    fun chooseManual(p: String) {
        if (!carhosVisible || p !in auto.candidates) return
        manualPlate = p
        render()
    }

    fun backToAuto() {
        manualPlate = null
        render()
    }

    /** 현재 공식 패키지가 있으면 우선하고, 아니면 설치된 카호스 앱만 인식한다. */
    val carhosPkg: String? by lazy {
        runCatching {
            if (packageManager.getLaunchIntentForPackage(CarhosVisibility.PACKAGE) != null)
                return@runCatching CarhosVisibility.PACKAGE
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            val remembered = Prefs(this).targetPkg
            val matches = packageManager.queryIntentActivities(intent, 0).mapNotNull { ri ->
                val pkg = ri.activityInfo.packageName
                if (pkg == packageName || pkg == READER_PKG) return@mapNotNull null
                pkg.takeIf { CarhosVisibility.verifiedLegacy(it, ri.loadLabel(packageManager).toString(), remembered) }
            }.distinct()
            matches.firstOrNull { it == remembered } ?: matches.singleOrNull()
        }.getOrNull()
    }

    private fun isCarhos(pkg: String) = pkg == CarhosVisibility.PACKAGE || CarhosVisibility.isCarhos(pkg, carhosPkg)
    private var lastPkg = ""

    private fun clearVehicle() {
        auto = Detect(null, emptyList(), "none")
        manualPlate = null
        toks = emptyList()
        screen = ""
        phoneFor.clear()
        pastSnippet.clear()
        saveKey = null
    }

    private fun leave(pkg: String, keepVehicle: Boolean) {
        carhosVisible = false
        lastPkg = pkg
        saveKey = null
        overlay?.hide()
        if (!keepVehicle) clearVehicle()
    }

    private fun scan(pkg: String, texts: List<String>, selFlags: BooleanArray) {
        val ov = overlay ?: return
        val verified = if (pkg == CarhosVisibility.PACKAGE) pkg else carhosPkg
        when (CarhosVisibility.transition(lastPkg, pkg, verified, packageName)) {
            CarhosVisibility.Action.IGNORE -> return
            CarhosVisibility.Action.HIDE -> { leave(pkg, keepVehicle = false); return }
            CarhosVisibility.Action.CAMERA -> { leave(pkg, keepVehicle = true); return }
            CarhosVisibility.Action.ENTER -> {
                clearVehicle()
                ov.collapse()
            }
            CarhosVisibility.Action.REFRESH -> Unit
        }
        carhosVisible = true
        lastPkg = pkg
        if (prefs.targetPkg != pkg) prefs.targetPkg = pkg

        val all = LinkedHashSet<String>()
        val sel = LinkedHashSet<String>()
        val seq = ArrayList<Tok>()
        val text = StringBuilder()
        texts.forEachIndexed { i, t -> take(t, selFlags.getOrElse(i) { false }, all, sel, seq, text) }
        // 이전 차량에 새 화면의 전화번호를 연결하지 않는다. 진행 중인 방송은 기존 큐에서 재생한다.
        toks = seq
        screen = text.toString().replace(Regex("\\s+"), " ")
        val next = when {
            sel.size == 1 -> Detect(sel.first(), if (all.size > 1) all.take(12) else emptyList(), "selected")
            all.size == 1 -> Detect(all.first(), emptyList(), "single")
            all.isEmpty() -> Detect(null, emptyList(), "none")
            else -> Detect(null, all.take(12), "many")
        }
        if (next.plate != auto.plate || next.source != auto.source ||
            manualPlate?.let { it !in next.candidates } == true) manualPlate = null
        auto = next
        render()
        ov.show()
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
            auto.source == "selected" -> "선택된 차량에서 자동 인식"
            auto.source == "single" -> "화면에서 자동 인식"
            auto.source == "many" -> "차량이 여러 대 보입니다. 방송할 차량을 누르세요."
            else -> "카호스에서 차량을 선택하세요."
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
        if (Status.speaking || System.currentTimeMillis() < lockUntil) return
        lockUntil = System.currentTimeMillis() + 3000
        if (prefs.forward && !Contact.isSelf(prefs.forwardHost)) Remote.send(this, kind, p)
        else {
            AnnounceService.start(this)
            Announcer.get(this).enqueue(kind, p, "이 기기")
        }
    }
}
