package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * 카호스 앱 입고 자동 처리 (사장님이 손으로 하던 순서 그대로 대신 누름)
 *  1. 카호스 첫 화면(목록)까지 돌아가서 검색 열기
 *  2. 차번호 넣고 맨 위 '등록하기' (= 새 정비 등록. 검색 결과의 예전 정비는 절대 열지 않음)
 *  3. 고객 미등록이면 '고객 등록' → 전화번호로 찾아서 고르거나, 없으면 신규 고객(차종+뒤4자리)
 *  4. 주행거리 입력 → 저장
 *  5. 입고완료
 */
class Intake(
    private val svc: AccessibilityService,
    private val pkg: String,
    private var plate: String,   // 예: 39도9324 (비었으면 전화번호로 카호스에서 찾음)
    private var phone: String,   // 숫자만, 없으면 "" (그러면 휴대폰 연락처에서 차 이름+뒤4자리로 찾아 봄)
    private val km: String,      // 숫자만, 없으면 ""
    private val launcher: String?, // 카호스 첫 화면 이름 (성열카 매니저가 알려 줌)
    private val fallback: String?, // 못 찾으면 쓸 차번호 (플로팅 창의 차)
    private val update: Boolean,   // true: 새 입고가 아니라 지금 열린 차 화면에 빈칸(전화·주행거리)만 채움
    private val report: (String) -> Unit,
    /** 멈추거나(항상) 끝나면(기록 모드일 때) 이번 입고 기록(JSON)을 넘김 */
    private val dump: (result: String, json: String) -> Unit = { _, _ -> },
    /** 전화번호를 안 찍었을 때: (차번호, 카호스 차 화면 글) → 휴대폰 연락처에서 확실히 맞는 번호 (없으면 "") */
    private val contacts: (plate: String, snippet: String) -> String = { _, _ -> "" },
    /** 입고가 잘 끝나면: (차번호, 전화번호, 카호스 차 화면 글) → 휴대폰 연락처에 없으면 '차 이름 뒤4자리'로 저장 */
    private val finished: (plate: String, phone: String, snippet: String) -> Unit = { _, _, _ -> },
) {
    companion object {
        @Volatile var running = false
        /** 이 앱 버전 (기록에 남김) */
        @Volatile var version = 0L
    }

    /** 화면 읽기·누르기를 하는 곳 (테스트에서는 가짜 화면으로 바꿈) */
    internal var dev: Device = SvcDevice(svc)

    private val input = JSONObject()
    private val trace = Trace(input.put("plate", plate).put("phone", phone).put("km", km)
        .put("launcher", launcher ?: JSONObject.NULL).put("fallback", fallback ?: JSONObject.NULL).put("update", update).put("pkg", pkg))

    private fun say(msg: String) { trace.say(msg); report(msg) }

    /** 카호스에 이 차 정비 이력이 있는지 (있으면 '기존 고객 정보 수정', 없으면 '새 고객으로 등록') */
    @Volatile private var hasHistory = false

    private class Stop(msg: String) : Exception(msg)

    fun start() {
        if (running) { say("카호스 입고 처리 중입니다. 잠시만 기다려 주세요."); return }
        running = true
        thread(name = "intake") {
            try { execute() } finally { running = false }
        }
    }

    /** 입고 처리 (끝날 때까지 기다림). 결과: "ok" / "stop" / "error" */
    /** 끝 알림에 덧붙일 주의 (예: 주행거리를 못 넣음) */
    private var warn = ""
    /** 카호스 차 화면 글 (차 이름 찾기용) */
    private var carText = ""

    internal fun execute(): String {
        val (result, msg) = try {
            if (update) { runUpdate(); "ok" to "✓ $plate 카호스 정보 추가 완료$warn" }
            else { run(); "ok" to "✓ $plate 카호스 입고 등록 완료$warn" }
        }
        catch (e: Stop) { "stop" to "카호스 입고 멈춤: ${e.message}" }
        catch (e: Exception) { "error" to "카호스 입고 오류: ${e.message ?: e.javaClass.simpleName}" }
        // 끝나면 이 고객을 휴대폰 연락처에도 (없을 때만 — 이름·번호 같이)
        if (result == "ok" && phone.isNotEmpty() && plate.isNotEmpty()) try { finished(plate, phone, carText) } catch (_: Exception) {}
        // 멈추면 그때 화면과 지금까지 누른 순서를 기록으로 남김 (스크린샷 대신)
        try { dump(result, trace.json(root(), result, msg, version)) } catch (_: Exception) {}
        say(if (result == "ok") msg else "$msg (화면 기록 저장됨)")
        return result
    }

    // ───────── 순서 ─────────

    private fun run() {
        say(if (plate.isNotEmpty()) "$plate 카호스 입고 시작…" else "전화번호 ${prettyPhone(phone)} 로 카호스에서 차 찾는 중…")
        goHomeAndOpenSearch()
        val edit = waitNode(5000) { editables(it).firstOrNull() } ?: throw Stop("검색칸을 못 찾음")

        // 차번호를 못 찍었으면: 카호스 검색에 전화번호 → 나온 이력의 차번호 (없으면 플로팅 창의 차)
        if (plate.isEmpty()) {
            if (phone.isNotEmpty()) {
                setText(edit, phone)
                val re = Regex("(?:[가-힣]{2})?\\d{2,3}[가-힣]\\d{4}")
                val found = waitNode(3000) { r -> all(r).firstOrNull { n ->
                    val t = n.text?.toString()?.replace(" ", "") ?: return@firstOrNull false
                    !n.isEditable && !t.contains("\"") && re.containsMatchIn(t)
                } }
                found?.text?.toString()?.replace(" ", "")?.let { t -> re.find(t)?.value }?.let { plate = it }
                if (plate.isNotEmpty()) say("전화번호로 찾은 차: $plate")
            }
            if (plate.isEmpty()) plate = fallback.orEmpty().also { if (it.isNotEmpty()) say("전화번호로 차를 못 찾아 플로팅 창의 차 $it 로 등록") }
            if (plate.isEmpty()) throw Stop("차번호를 모름 — 번호판을 찍어 주세요")
        }

        // 차번호 검색 → 맨 위 '등록하기' (새 정비)
        setText(edit, plate)
        val reg = waitNode(8000) { r -> exact(r, "등록하기") ?: exact(r, "신규 등록하기") }
            ?: throw Stop("'등록하기' 버튼이 안 나타남")
        // 검색 결과 아래에 예전 이력이 있으면 재방문 차량 (그래도 누르는 건 맨 위 '등록하기'뿐 — 예전 정비는 열지 않음)
        fun history(r: AccessibilityNodeInfo) = all(r).any { n ->
            val t = n.text?.toString() ?: return@any false
            !n.isEditable && !t.contains("신규 등록") && !t.contains("\"") && t.replace(" ", "").contains(plate)
        }
        val seen = waitNode(2000) { r -> if (hasText(r, "검색 결과가 없어요") || history(r)) r else null }
        val returning = seen != null && !hasText(seen, "검색 결과가 없어요")
        hasHistory = returning
        say(if (returning) "$plate 재방문 차량 — 새 정비로 등록" else "$plate 신규 차량 — 새로 등록")
        click(reg)
        val detail = waitNode(10000) { r -> dialogs(r); exact(r, "입고완료") ?: exact(r, "고객 등록") }
            ?: throw Stop("새 정비 화면이 안 열림")
        sleep(300)
        val snippet = texts(root() ?: detail).joinToString(" ")
        carText = snippet

        // 고객
        if (phone.isEmpty()) phone = fromContacts(snippet)
        if (phone.isEmpty()) say("$plate 전화번호를 안 찍었고 연락처에도 없어 고객 등록은 건너뜀")
        if (phone.isNotEmpty()) {
            scrollToText("고객 정보")   // 화면 아래쪽에 있어서 안 보이면 내려서 확인
            if (hasText(root(), "미등록")) customer(snippet, returning)
            if (!hasText(root(), "미등록") && customerHasNoPhone()) addPhoneToExisting()
        }

        // 주행거리
        if (km.isNotEmpty()) mileage()

        // 입고완료
        // 아래로 내려가 있으면 '입고완료' 버튼이 안 보이므로 위로 올려서 찾음
        var done = waitNode(2500) { r -> dialogs(r); exact(r, "입고완료") }
        for (i in 0 until 6) {
            if (done != null) break
            root()?.let { r -> all(r).firstOrNull { it.isScrollable }?.let { act(it, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) } }
            sleep(350)
            done = root()?.let { exact(it, "입고완료") }
        }
        if (done == null) throw Stop("'입고완료' 버튼을 못 찾음")
        click(done)
        waitNode(1500) { r -> exact(r, "확인") ?: exact(r, "입고완료하기") }?.let { click(it) }
    }

    /**
     * 전화번호를 안 찍었으면 휴대폰 연락처에서 찾음: 이름이 '차 이름+뒤4자리'(예: GV80 6677) 또는 차번호 전체인 연락처만.
     * (뒤 4자리만 맞는 연락처는 다른 고객일 수 있어 카호스에 넣지 않음)
     */
    private fun fromContacts(snippet: String): String {
        say("$plate 전화번호를 안 찍어서 휴대폰 연락처에서 찾는 중…")
        val p = try { contacts(plate, snippet) } catch (_: Exception) { "" }.filter(Char::isDigit)
        if (p.length !in 9..11 || !p.startsWith("0")) return ""
        input.put("contactPhone", p)
        say("$plate 연락처에서 찾은 번호 ${prettyPhone(p)} 로 고객 등록")
        return p
    }

    /** 이미 입고한 차: 열려 있는 그 차 화면에서 빈칸만 채움 (새 정비 만들지 않음) */
    private fun runUpdate() {
        hasHistory = true   // 이미 입고한 차 = 이력 있음
        say("$plate 카호스에 정보 추가 중…")
        launch()
        val r = waitNode(5000) { r -> if (hasText(r, plate) && (hasText(r, "고객 정보") || exact(r, "입고완료") != null || exact(r, "고객") != null)) r else null }
            ?: throw Stop("카호스에서 $plate 화면이 열려 있지 않음 — 그 차를 열어 두고 다시 찍어 주세요")
        val snippet = texts(r).joinToString(" ")
        carText = snippet
        if (phone.isEmpty()) phone = fromContacts(snippet)
        if (phone.isNotEmpty()) {
            scrollToText("고객 정보")
            when {
                hasText(root(), "미등록") -> customer(snippet, true)
                customerHasNoPhone() -> addPhoneToExisting()
                else -> say("$plate 에는 이미 고객 전화번호가 있어 그대로 둠")
            }
        }
        if (km.isNotEmpty()) mileage()
    }

    /**
     * 칸 이름(예: '전화번호')에 해당하는 입력칸.
     *  1) 입력칸 자체의 안내 글(예: '전화번호 입력')에 칸 이름이 있으면 그 칸
     *  2) 칸 이름 글자(글자·설명 어느 쪽이든)를 찾아 그 바로 아래 입력칸
     *  3) 그래도 없으면 화면 순서 (고객 등록 화면: 이름이 첫째, 전화번호가 둘째 칸)
     */
    private fun fieldUnder(r: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        val eds = editables(r).map { it to Rect().also { b -> it.getBoundsInScreen(b) } }.sortedBy { it.second.top }
        if (eds.isEmpty()) return null
        val key = label.replace(" ", "")
        eds.firstOrNull { (n, _) -> hintsOf(n).any { it.startsWith(key) } }?.let { return it.first }
        val lb = all(r).firstOrNull { n -> !n.isEditable &&
            listOfNotNull(n.text, n.contentDescription).any { it.toString().replace(" ", "").startsWith(key) } }
        if (lb != null) {
            val lr = Rect(); lb.getBoundsInScreen(lr)
            eds.filter { it.second.top >= lr.top - 10 && it.second.bottom > lr.bottom - 10 }
                .minByOrNull { kotlin.math.abs(it.second.top - lr.bottom) }?.let { return it.first }
        }
        return when (key) { "이름" -> eds.getOrNull(0)?.first; "전화번호" -> eds.getOrNull(1)?.first; else -> null }
    }

    /** 입력칸의 안내 글들 (띄어쓰기 뺌). 글자가 비어 안내 글이 보이는 칸이면 그 글도 */
    private fun hintsOf(n: AccessibilityNodeInfo): List<String> {
        val out = listOfNotNull(n.hintText, n.contentDescription).map { it.toString() }.toMutableList()
        if (n.isShowingHintText) n.text?.let { out.add(it.toString()) }
        return out.map { it.replace(" ", "") }.filter { it.isNotEmpty() }
    }

    /** 입력칸에 지금 들어 있는 글 (안내 글만 보이면 빈칸) */
    private fun valueOf(n: AccessibilityNodeInfo?): String =
        if (n == null || n.isShowingHintText) "" else n.text?.toString()?.trim().orEmpty()

    /** 화면 맨 아래쪽 버튼 누르기 (키보드를 내리고). 안 넘어가면 손가락으로 한 번 더 */
    private fun clickBottom(text: String, stillHere: (AccessibilityNodeInfo) -> Boolean) {
        root()?.let { r -> editables(r).forEach { act(it, AccessibilityNodeInfo.ACTION_CLEAR_FOCUS) } }
        sleep(250)
        val r = root() ?: throw Stop("화면을 못 읽음")
        val btn = all(r).filter { !it.isEditable && it.text?.toString()?.trim() == text }
            .maxByOrNull { Rect().also { b -> it.getBoundsInScreen(b) }.top } ?: throw Stop("'$text' 버튼을 못 찾음")
        click(btn)
        if (waitNode(2500) { r2 -> if (!stillHere(r2)) r2 else null } == null) {
            val b = Rect(); btn.getBoundsInScreen(b)
            tap(b.exactCenterX(), b.exactCenterY(), 60)
            sleep(600)
        }
    }

    /** 카호스를 앞으로 꺼내고, 첫 화면(목록)까지 뒤로 간 다음 검색 열기 */
    private fun goHomeAndOpenSearch() {
        launch()
        repeat(16) {
            sleep(450)
            val r = root()
            if (r == null || r.packageName?.toString() != pkg) { launch(); return@repeat }
            dialogs(r)
            if (isSearchPage(r)) {
                // 이전 검색어 지우고 시작
                return
            }
            val bar = searchBar(r)
            if (bar != null && (hasText(r, "의뢰일 기준") || hasText(r, "최근") || hasText(r, "진행상태"))) {
                click(bar)
                waitNode(4000) { if (isSearchPage(it)) it else null } ?: throw Stop("검색 화면이 안 열림")
                return
            }
            back()
        }
        throw Stop("카호스 첫 화면으로 못 돌아감")
    }

    /** 번호 없는 기존 고객: 고객 등록 화면에서 이름은 그대로, 전화번호만 넣고 등록 → '기존 고객 정보 수정하기' */
    private fun addPhoneToExisting() {
        val pretty = prettyPhone(phone)
        val btn = exact(root(), "고객 등록") ?: exact(root(), "고객 수정") ?: exact(root(), "수정")
        if (btn == null) { say("$plate 기존 고객 전화번호 칸을 못 찾음 — 전화번호($pretty)는 직접 넣어 주세요"); return }
        click(btn)
        val r = waitNode(6000) { r -> if (exact(r, "신규 고객 추가") != null || editables(r).size >= 2) r else null }
        if (r == null || exact(r, "신규 고객 추가") != null) {
            // 고객 목록이 열리면 건드리지 않고 돌아감
            if (r != null) back()
            say("$plate 기존 고객 수정 화면이 아님 — 전화번호($pretty)는 직접 넣어 주세요"); sleep(800); return
        }
        setField("전화번호", phone, digits = true)   // 이름은 그대로 둠
        clickBottom(if (exact(root(), "등록") != null) "등록" else "저장") { r2 -> hasText(r2, "거래처명") &&
            all(r2).none { it.text?.toString()?.contains("기존 고객 정보 수정") == true } }
        val pick = waitNode(5000) { r2 -> all(r2).firstOrNull { !it.isEditable && it.text?.toString()?.contains("기존 고객 정보 수정") == true } }
        if (pick != null) click(pick)
        waitNode(10000) { r2 -> dialogs(r2); detail(r2) } ?: throw Stop("고객 전화번호 저장 후 돌아오지 않음")
        say("$plate 기존 고객에 전화번호 $pretty 추가")
        sleep(250)
    }

    /** 고객 정보 칸의 '전화번호' 바로 뒤가 '-' 이면 번호 없는 고객 */
    private fun customerHasNoPhone(): Boolean {
        val t = root()?.let { texts(it).map { x -> x.trim() } } ?: return false
        val i = t.indexOf("전화번호")
        return i >= 0 && t.getOrNull(i + 1) == "-"
    }

    private fun customer(snippet: String, returning: Boolean) {
        click(exact(root(), "고객 등록") ?: return)
        waitNode(6000) { r -> exact(r, "신규 고객 추가") } ?: throw Stop("고객 목록 화면이 안 열림")
        val search = waitNode(3000) { editables(it).firstOrNull() } ?: throw Stop("고객 검색칸을 못 찾음")
        setText(search, phone)
        val pretty = prettyPhone(phone)
        say("$plate 카호스 고객 찾는 중 ($pretty)…")
        // 기존 고객 줄: 검색칸 아래에 '010-1234-5678' 처럼 하이픈 넣어 보이는 번호.
        // 검색칸 안 글자(01012345678)나 '신규 고객으로 추가' 같은 안내 줄은 고객이 아님
        // (예전에는 이걸 기존 고객으로 알고 눌러서, 이름 칸에 전화번호가 채워진 신규 고객 화면에서 멈췄음)
        val searchBottom = Rect().also { search.getBoundsInScreen(it) }.bottom
        val row = waitNode(2500) { r -> all(r).firstOrNull { n ->
            val t = n.text?.toString() ?: return@firstOrNull false
            val b = Rect(); n.getBoundsInScreen(b)
            !n.isEditable && t.contains(pretty) && b.top >= searchBottom - 5 &&
                !t.contains("신규") && !t.contains("추가") && !t.contains("\"") && !t.contains("'")
        } }
        // 재방문 차량인데 전화번호로 못 찾으면: 번호 없이 이력만 있는 고객일 수 있음 → 차번호 뒤 4자리로 찾기 (예: 봉고3 7926)
        var byPlate: AccessibilityNodeInfo? = null
        if (row == null && returning) {
            val last4 = plate.takeLast(4)
            setText(editables(root() ?: return).firstOrNull() ?: return, last4)
            fun hitsOf(r: AccessibilityNodeInfo) = all(r).filter { n ->
                val t = n.text?.toString() ?: return@filter false
                !n.isEditable && t.replace(" ", "").endsWith(last4) && !t.contains("-")
            }
            waitNode(2000) { r -> if (hitsOf(r).isNotEmpty()) r else null }
            sleep(300)
            val hits = root()?.let { hitsOf(it) }.orEmpty()
            if (hits.size == 1) byPlate = hits[0]
            else if (hits.size > 1) say("$plate 뒤 4자리가 같은 고객이 여러 명이라 새 고객으로 등록합니다.")
        }
        if (row != null) {
            say("$plate 기존 고객(${pretty}) 연결")
            click(row)
        } else if (byPlate != null) {
            say("$plate 기존 고객 '${byPlate.text}' 연결")
            click(byPlate)
        } else {
            // 검색 결과가 없으면 카호스는 '+ "01012345678" 신규 등록' 줄을 보여 줌 (사장님 확인 2026-12-18) → 그걸 누름.
            // 그 줄이 없을 때만 위쪽 '신규 고객 추가'
            val add = waitNode(2500) { r -> newCustomerRow(r) } ?: exact(root(), "신규 고객 추가")
                ?: throw Stop("'신규 등록'·'신규 고객 추가'를 못 찾음")
            say("$plate 새 고객 등록 화면 여는 중…")
            click(add)
            waitNode(6000) { r -> if (isCustomerForm(r)) r else null } ?: throw Stop("신규 고객 화면이 안 열림")
            fillNewCustomer(snippet)
        }
        // 기존 고객을 눌렀는데 신규 고객 입력 화면이 열렸으면 (카호스가 검색어를 이름 칸에 넣어 둠) 그대로 채워서 등록
        val back = waitNode(4000) { r -> dialogs(r); detail(r) ?: if (isCustomerForm(r)) r else null }
        if (back != null && detail(back) == null && isCustomerForm(back)) {
            say("$plate 고객 입력 화면이 열려 새 고객으로 등록합니다")
            fillNewCustomer(snippet)
        }
        waitNode(10000) { r -> dialogs(r); detail(r) } ?: throw Stop("고객 등록 후 정비 화면으로 안 돌아옴")
        sleep(250)
    }

    /** 고객 검색 결과 없음 줄: '+ "01012345678" 신규 등록' (글자가 한 칸이든 나뉘어 있든) */
    private fun newCustomerRow(r: AccessibilityNodeInfo): AccessibilityNodeInfo? = all(r).firstOrNull { n ->
        !n.isEditable && listOfNotNull(n.text, n.contentDescription).any { x ->
            val t = x.toString().replace(" ", "")
            t.contains("신규등록") && !t.contains("신규등록하기")
        }
    }

    /** 신규 고객(고객 등록) 입력 화면인지: '거래처명' 칸 이름과 입력칸 두 개 이상 */
    // (고객 목록은 입력칸이 검색칸 하나뿐. 카호스가 앞 화면 글을 남겨 둘 수 있어 '신규 고객 추가' 글이 보여도 입력칸으로 판단)
    private fun isCustomerForm(r: AccessibilityNodeInfo) =
        editables(r).size >= 2 && hasText(r, "거래처명") && fieldUnder(r, "전화번호") != null &&
            (!hasText(r, "신규 고객 추가") || editables(r).size >= 3)

    /** 신규 고객 화면 채우고 등록: 이름 = 차종+뒤4자리, 전화번호 */
    private fun fillNewCustomer(snippet: String) {
        val pretty = prettyPhone(phone)
        val name = CarName.contactName(snippet, plate) ?: plate
        say("$plate 새 고객 '$name' ($pretty) 입력 중…")
        // 카호스가 검색어(전화번호·뒤4자리 '0765')를 이름 칸에 조금 늦게 채워 넣으므로, 그게 끝난 뒤에 덮어씀
        sleep(700)
        setField("이름", name, digits = false)
        setField("전화번호", phone, digits = true)
        // 마지막으로 두 칸이 그대로인지 다시 확인 (카호스가 뒤늦게 이름 칸을 바꾸는 경우·전화번호가 이름 칸에 들어가는 일 방지)
        sleep(300)
        if (valueOf(root()?.let { fieldUnder(it, "이름") }) != name) setField("이름", name, digits = false)
        if (valueOf(root()?.let { fieldUnder(it, "전화번호") }).filter(Char::isDigit) != phone) setField("전화번호", phone, digits = true)
        if (valueOf(root()?.let { fieldUnder(it, "이름") }) != name) throw Stop("이름 칸이 '$name' 로 안 바뀜 (${fieldsSummary()})")
        // 새 고객 화면은 '등록', 기존 고객 수정 화면은 '저장' 버튼
        val btn = if (exact(root(), "등록") != null) "등록" else "저장"
        say("$plate 고객 '$name' ($pretty) $btn")
        clickBottom(btn) { r2 -> hasText(r2, "거래처명") && !hasText(r2, "기존 고객 정보 수정") && !hasText(r2, "새 고객으로") && !hasText(r2, "신규 고객으로") }
    }

    /**
     * 주행거리 넣기. 카호스 화면 모양이 여러 가지라:
     *  - 처음이면 '주행거리 입력' 버튼, 재방문이면 예전 숫자('45,000km')가 '주행거리' 옆에 보임 → 그걸 누름
     *  - 입력칸에 예전 숫자가 있으면 지우고 새 숫자로, 들어갔는지 읽어서 확인 (안 들어가면 붙여넣기로 다시)
     *  - '저장'·'확인'·'완료' 중 있는 버튼
     *  - 못 하면 조용히 넘어가지 않고 알림으로 알려 줌
     */
    private fun mileage() {
        val kmPretty = km.reversed().chunked(3).joinToString(",").reversed()
        var link: AccessibilityNodeInfo? = null
        for (i in 0 until 6) {
            val r = root() ?: break
            link = mileageLink(r)
            if (link != null) break
            scrollDown(r); sleep(350)
        }
        if (link == null) { warn += "\n⚠ 주행거리 ${kmPretty}km 는 못 넣었습니다. 직접 넣어 주세요."; say("⚠ $plate 주행거리 칸을 못 찾음 — 주행거리 ${kmPretty}km 는 직접 넣어 주세요 (${fieldsSummary()})"); return }
        // 이미 같은 숫자가 들어 있으면 그대로 둠
        if (link.text?.toString()?.filter(Char::isDigit) == km) { say("$plate 주행거리 ${kmPretty}km 이미 들어 있음"); return }
        click(link)
        val ed = waitNode(5000) { editables(it).firstOrNull() }
            ?: throw Stop("주행거리 입력칸이 안 열림 (${fieldsSummary()})")
        fun now() = valueOf(root()?.let { editables(it).firstOrNull() }).filter(Char::isDigit)
        for (way in 0 until 3) {
            val n = root()?.let { editables(it).firstOrNull() } ?: ed
            act(n, AccessibilityNodeInfo.ACTION_FOCUS)
            if (way == 1) { val b = Rect(); n.getBoundsInScreen(b); tap(b.left + 30f, b.exactCenterY(), 50); sleep(300) }
            if (way < 2) act(n, AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, km)
            }) else paste(n, km)
            sleep(350)
            if (now() == km) break
        }
        if (now() != km) throw Stop("주행거리 칸에 $km 이 안 들어감 (지금: '${now()}')")
        root()?.let { r -> editables(r).forEach { act(it, AccessibilityNodeInfo.ACTION_CLEAR_FOCUS) } }
        sleep(200)
        val save = listOf("저장", "확인", "완료", "입력").firstNotNullOfOrNull { exact(root(), it) }
            ?: throw Stop("주행거리 '저장' 버튼을 못 찾음 (${fieldsSummary()})")
        click(save)
        waitNode(6000) { r -> detail(r) } ?: throw Stop("주행거리 저장 후 돌아오지 않음")
        say("$plate 주행거리 ${kmPretty}km 입력")
        sleep(250)
    }

    /** 주행거리를 넣으러 누를 곳: '주행거리 입력' 버튼, 아니면 '주행거리' 글자 옆·아래의 숫자(km) */
    private fun mileageLink(r: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = all(r).filter { !it.isEditable }
        nodes.firstOrNull { n -> listOfNotNull(n.text, n.contentDescription).any { it.toString().replace(" ", "").trim() == "주행거리입력" } }
            ?.let { return it }
        // 주행가능거리(남은 거리)는 제외
        val label = nodes.firstOrNull { n -> n.text?.toString()?.replace(" ", "")?.let { it.startsWith("주행거리") && !it.contains("가능") } == true }
            ?: return null
        // '주행거리 45,000km' 처럼 한 칸에 숫자까지 있으면 그 칸
        if (label.text.toString().any(Char::isDigit)) return label
        val lr = Rect(); label.getBoundsInScreen(lr)
        val val_ = Regex("^[\\d,.\\s]+(km|KM|㎞)?$|^-$|입력")
        return nodes.filter { n -> n !== label && n.text?.toString()?.trim()?.let { val_.containsMatchIn(it) } == true }
            .map { it to Rect().also { b -> it.getBoundsInScreen(b) } }
            // 같은 줄 오른쪽이나 바로 아래
            .filter { (_, b) -> (kotlin.math.abs(b.centerY() - lr.centerY()) < 60 && b.left >= lr.left) || (b.top >= lr.top && b.top - lr.bottom < 150) }
            .minByOrNull { (_, b) -> kotlin.math.abs(b.centerY() - lr.centerY()) + kotlin.math.abs(b.left - lr.right) }?.first
            ?: label
    }

    /**
     * 중간에 뜨는 물음 처리 ('차량 주인이 바뀌었나요?' 등):
     *  이 차 이력이 있으면 '기존 고객 정보 수정', 이력이 없으면 '새 고객으로 등록'
     */
    private fun dialogs(r: AccessibilityNodeInfo) {
        val nodes = all(r).filter { !it.isEditable }
        fun find(p: String) = nodes.firstOrNull { n ->
            listOfNotNull(n.text, n.contentDescription).any { it.toString().trim().startsWith(p) }
        }
        val edit = find("기존 고객 정보 수정") ?: return
        val asNew = find("새 고객으로 등록") ?: find("신규 고객으로 등록")
        if (!hasHistory && asNew != null) { say("$plate 이력이 없어 새 고객으로 등록"); click(asNew) }
        else click(edit)
    }

    // ───────── 화면 판별 ─────────

    private fun isSearchPage(r: AccessibilityNodeInfo) =
        exact(r, "검색") != null && editables(r).isNotEmpty() && !hasText(r, "신규 고객 추가")

    private fun searchBar(r: AccessibilityNodeInfo) =
        all(r).firstOrNull { n -> listOfNotNull(n.text, n.contentDescription, n.hintText).any { it.toString().contains("차량번호") } }

    // ───────── 도구 ─────────

    private fun root(): AccessibilityNodeInfo? = try { dev.root() } catch (_: Exception) { null }

    private fun launch() {
        trace.global(root(), "launch")
        if (!dev.launch(pkg, launcher)) throw Stop("카호스 앱을 찾지 못함")
    }

    private fun back() { trace.global(root(), "back"); dev.back() }

    private fun tap(x: Float, y: Float, ms: Long) { trace.global(root(), "tap", x, y); dev.tap(x, y, ms) }

    /** 칸에 동작 하나 (기록에 남김) */
    private fun act(n: AccessibilityNodeInfo, action: Int, args: Bundle? = null): Boolean {
        val idx = trace.screen(root())
        val ok = try { if (args == null) n.performAction(action) else n.performAction(action, args) } catch (_: Exception) { false }
        trace.act(idx, n, action, args, ok)
        return ok
    }

    private fun all(r: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo, d: Int) {
            if (out.size > 3000 || d > 80) return
            if (!n.isVisibleToUser) return
            out.add(n)
            for (i in 0 until n.childCount) (try { n.getChild(i) } catch (_: Exception) { null })?.let { walk(it, d + 1) }
        }
        walk(r, 0)
        return out
    }

    private fun texts(r: AccessibilityNodeInfo) = all(r).mapNotNull { (it.text ?: it.contentDescription)?.toString() }

    private fun hasText(r: AccessibilityNodeInfo?, t: String) = r != null && all(r).any {
        it.text?.toString()?.contains(t) == true || it.contentDescription?.toString()?.contains(t) == true
    }

    private fun exact(r: AccessibilityNodeInfo?, t: String): AccessibilityNodeInfo? = r?.let { all(it).firstOrNull { n ->
        !n.isEditable && (n.text?.toString()?.trim() == t || n.contentDescription?.toString()?.trim() == t)
    } }

    private fun editables(r: AccessibilityNodeInfo) = all(r).filter { it.isEditable }

    private fun hintOf(n: AccessibilityNodeInfo) = (n.hintText ?: n.text ?: "").toString()

    private fun waitNode(ms: Long, find: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val until = dev.now() + ms
        while (dev.now() < until) {
            root()?.let { r -> find(r)?.let { return it } }
            sleep(150)
        }
        return null
    }

    private fun click(n: AccessibilityNodeInfo) {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c != null && act(c, AccessibilityNodeInfo.ACTION_CLICK)) { sleep(300); return }
        // 누르기 안 되는 화면이면 손가락으로 톡
        val b = Rect(); n.getBoundsInScreen(b)
        tap(b.exactCenterX(), b.exactCenterY(), 60)
        sleep(400)
    }

    /**
     * 칸 이름에 해당하는 입력칸에 확실히 넣기. 넣을 때마다 다시 읽어서 확인하고, 안 됐으면 다른 방법으로:
     *  1) 그 칸을 눌러 입력 상태로 만든 뒤 글 넣기
     *  2) 그 칸 왼쪽 끝을 손가락으로 톡 (플로팅 창에 가리지 않게) → 글 넣기
     *  3) 톡 → 칸 안의 글 모두 선택 → 붙여넣기 (글 넣기가 안 먹히는 칸용)
     * (카호스는 고객 검색에 쓴 전화번호를 새 고객 이름 칸에 미리 채워 두므로, 이름 칸은 반드시 덮어써야 함)
     */
    private fun setField(label: String, value: String, digits: Boolean) {
        fun ok() = valueOf(root()?.let { fieldUnder(it, label) }).let { now ->
            if (digits) now.filter(Char::isDigit) == value else now == value
        }
        for (way in 0 until 3) {
            val r = root() ?: throw Stop("화면을 못 읽음")
            val n = fieldUnder(r, label) ?: throw Stop("'$label' 칸을 못 찾음 (${fieldsSummary()})")
            if (way == 0) {
                act(n, AccessibilityNodeInfo.ACTION_CLICK)
            } else {
                val b = Rect(); n.getBoundsInScreen(b)
                tap(b.left + 30f, b.exactCenterY(), 50)
            }
            sleep(400)
            val n2 = root()?.let { fieldUnder(it, label) } ?: n
            act(n2, AccessibilityNodeInfo.ACTION_FOCUS)
            if (way < 2) {
                act(n2, AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                })
            } else {
                paste(n2, value)
            }
            sleep(400)
            if (ok()) return
        }
        throw Stop("'$label' 칸에 '$value' 입력이 안 됨 (${fieldsSummary()})")
    }

    /** 칸 안의 글을 모두 골라 클립보드 글로 바꿈 */
    private fun paste(n: AccessibilityNodeInfo, value: String) {
        try {
            dev.clip(value)
            val len = valueOf(n).length.coerceAtLeast(n.text?.length ?: 0)
            act(n, AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
            })
            sleep(150)
            act(n, AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Exception) {}
    }

    /** 멈췄을 때 알림에 보여 줄 입력칸 요약 (어느 칸에 뭐가 들어 있는지) */
    private fun fieldsSummary(): String {
        val r = root() ?: return "화면 없음"
        return editables(r).take(4).mapIndexed { i, n ->
            val h = (n.hintText ?: n.contentDescription)?.toString()?.take(10).orEmpty()
            "${i + 1}번 칸${if (h.isNotEmpty()) "($h)" else ""}='${valueOf(n).take(14)}'"
        }.joinToString(", ").ifEmpty { "입력칸 없음" }
    }

    private fun setText(n: AccessibilityNodeInfo, t: String) {
        act(n, AccessibilityNodeInfo.ACTION_FOCUS)
        act(n, AccessibilityNodeInfo.ACTION_CLICK)
        val ok = act(n, AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t)
        })
        if (!ok) throw Stop("'$t' 입력 실패")
        sleep(200)
    }

    /** 새 정비(차) 화면인지: 위쪽 버튼이든 아래쪽 고객·작업 정보든 하나라도 보이면 */
    private fun detail(r: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        if (exact(r, "입고완료") != null || exact(r, "고객 정보") != null || exact(r, "작업 정보") != null ||
            (exact(r, "고객") != null && exact(r, "차량 정보") != null)) r else null

    /** 그 글자가 화면에 보일 때까지 아래로 내림 (최대 5번) */
    private fun scrollToText(t: String) {
        for (i in 0 until 5) {
            val r = root() ?: return
            if (exact(r, t) != null) return
            scrollDown(r); sleep(350)
        }
    }

    private fun scrollDown(r: AccessibilityNodeInfo) {
        all(r).firstOrNull { it.isScrollable }?.let { act(it, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
    }

    private fun prettyPhone(d: String) = when (d.length) {
        11 -> "${d.take(3)}-${d.substring(3, 7)}-${d.takeLast(4)}"
        10 -> "${d.take(3)}-${d.substring(3, 6)}-${d.takeLast(4)}"
        else -> d
    }

    private fun sleep(ms: Long) = dev.sleep(ms)
}
