package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import kotlin.concurrent.thread

private typealias Node = AccessibilityNodeInfo

internal const val CARHOS_PACKAGE = "xyz.datium.hos"

/** 본체와 다른 프로세스에 있는 리더가 차번호별 요청을 관리한다. */
internal class IntakeReservations {
    private data class Entry(val owner: Any, val at: Long)
    private val recent = mutableMapOf<String, Entry>()

    @Synchronized fun claim(plate: String, owner: Any, now: Long): Boolean {
        recent.entries.removeAll { now - it.value.at >= 180_000L }
        if (plate.isBlank() || plate in recent) return false
        recent[plate] = Entry(owner, now)
        return true
    }

    // 조회가 오래 걸려도 등록 버튼을 누르는 시점부터 3분간 다시 만들지 않는다.
    @Synchronized fun markAttempt(plate: String, owner: Any, now: Long): Boolean {
        if (recent[plate]?.owner !== owner) return false
        recent[plate] = Entry(owner, now)
        return true
    }

    @Synchronized fun cancel(plate: String, owner: Any) {
        if (recent[plate]?.owner === owner) recent.remove(plate)
    }
}

/**
 * 카호스 앱 입고 자동 처리 (사장님이 손으로 하던 순서 그대로 대신 누름)
 * 지금 정비 → 추가 → 차량번호 입력 → 일치하는 차량 또는 새 차량 → 정비 등록 → 진행중.
 * 이전 버전의 검색 → 등록하기 → 입고완료도 지원한다. 고객을 선택하거나 상태를 바꾸기 전
 * 차량 전체 번호와 앱을 확인하며, 중복 입고나 정비 이력 중 하나를 임의로 고르지 않는다.
 */
class Intake internal constructor(
    private val svc: AccessibilityService,
    private val pkg: String,
    private var plate: String,   // 비었으면 전화번호로 카호스에서 찾음
    private var phone: String,   // 숫자만, 없으면 "" (그러면 휴대폰 연락처에서 차 이름+뒤4자리로 찾아 봄)
    private val km: String,      // 숫자만, 없으면 ""
    private val launcher: String?, // 구버전 본체에서 받더라도 앱을 다시 실행하지 않는다.
    private val fallback: String?, // 구형 요청의 직전 차량 번호. 자동 등록에는 사용하지 않는다.
    private val update: Boolean,   // true: 새 입고가 아니라 지금 열린 차 화면에 빈칸(전화·주행거리)만 채움
    private val report: (String) -> Unit,
    /** 멈추거나(항상) 끝나면(기록 모드일 때) 이번 입고 기록(JSON)을 넘김 */
    private val dump: (result: String, json: String) -> Unit = { _, _ -> },
    /** 전화번호를 안 찍었을 때: (차번호, 카호스 차 화면 글) → 휴대폰 연락처에서 확실히 맞는 번호 (없으면 "") */
    private val contacts: (plate: String, snippet: String) -> String = { _, _ -> "" },
    /** 입고가 잘 끝나면: (차번호, 전화번호, 카호스 차 화면 글) → 휴대폰 연락처에 없으면 '차 이름 뒤4자리'로 저장 */
    private val finished: (plate: String, phone: String, snippet: String) -> Unit = { _, _, _ -> },
    /** 연락처 유무나 화면 기록 설정에 관계없이 새 입고 등록을 확인한 뒤 한 번만 알린다. */
    private val onRegistered: () -> Unit = {},
    private val reservations: IntakeReservations = IntakeReservations(),
) {
    companion object {
        @Volatile var running = false
        /** 이 앱 버전 (기록에 남김) */
        @Volatile var version = 0L
    }

    /** 화면 읽기·누르기를 하는 곳 (테스트에서는 가짜 화면으로 바꿈) */
    internal var dev: Device = SvcDevice(svc)

    private val owner = Any()
    private val input = JSONObject()
    private val trace = Trace(input.put("plate", plate).put("phone", phone).put("km", km)
        .put("launcher", launcher ?: JSONObject.NULL).put("fallback", fallback ?: JSONObject.NULL).put("update", update).put("pkg", pkg))

    private fun say(msg: String) { trace.say(msg); report(msg) }

    /** 재방문 고객은 전화번호 외에 기존 차량명도 대조한다. */
    @Volatile private var hasHistory = false

    private class Stop(msg: String) : Exception(msg)

    fun start() {
        synchronized(Intake::class.java) {
            if (running) { say("카호스 입고 처리 중입니다. 잠시만 기다려 주세요."); return }
            running = true
        }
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
            if (pkg != CARHOS_PACKAGE) throw Stop("공식 카호스 앱에서만 등록할 수 있습니다.")
            plate = norm(plate)
            if (update) { runUpdate(); "ok" to "✓ $plate 카호스 정보 추가 완료$warn" }
            else { run(); "ok" to "✓ $plate 카호스 입고 등록 완료$warn" }
        }
        catch (e: Stop) {
            val info = if (registered) " 등록 버튼을 이미 눌렀습니다. 다시 누르기 전에 정비 목록을 확인해 주세요." else ""
            val stage = if (beforeRegistration && !update) "등록 전 중단 · " else ""
            "stop" to "카호스 입고 멈춤: $stage${e.message}$info"
        }
        catch (e: Exception) { "error" to "카호스 입고 오류: ${e.message ?: e.javaClass.simpleName}" }
        finally {
            if (beforeRegistration && !update) reservations.cancel(plate, owner)
        }
        if (result == "ok" && !update) {
            try { onRegistered() } catch (_: Exception) {
                // 창 표시 오류로 이미 등록된 차량의 결과가 바뀌지 않도록 한다.
                android.util.Log.w("Intake", "입고 완료 후 플로팅 창을 접지 못했습니다.")
            }
        }
        // 끝나면 이 고객을 휴대폰 연락처에도 (없을 때만 — 이름·번호 같이)
        if (result == "ok" && phone.isNotEmpty() && plate.isNotEmpty()) try { finished(plate, phone, carText) } catch (_: Exception) {}
        // 멈추면 그때 화면과 지금까지 누른 순서를 기록으로 남김 (스크린샷 대신)
        try { dump(result, trace.json(root(), result, msg, version)) } catch (_: Exception) {}
        say(msg)
        return result
    }

    // ───────── 순서 ─────────

    private var modern = false
    private var registered = false
    private var beforeRegistration = true

    private fun reservePlate() {
        if (!plateRe.matches(plate)) throw Stop("전체 차량번호를 확인해 주세요")
        if (!reservations.claim(plate, owner, dev.now()))
            throw Stop("방금 같은 차량의 입고를 요청했습니다. 지금 정비를 확인해 주세요.")
    }

    private fun run() {
        if (plate.isNotEmpty()) reservePlate()
        say(if (plate.isNotEmpty()) "$plate 카호스 입고 시작…" else "전화번호로 카호스에서 차 찾는 중…")
        modern = goHomeAndOpenSearch()
        if (plate.isBlank()) {
            if (modern) {
                val r = current()
                val search = searchBar(r) ?: throw Stop("차량번호를 입력하거나 번호판을 찍어 주세요")
                click(search)
                waitNode(4000) { if (isSearchPage(it)) it else null } ?: throw Stop("차량 검색 화면을 못 찾음")
            }
            findByPhone()
            reservePlate()
            if (modern) {
                // 검색 화면을 직접 연 경우에도 시스템 뒤로가기를 사용하지 않는다.
                val close = one(current(), "검색 닫기", "검색 취소", "검색 종료", "지금 정비")
                    ?: throw Stop("검색을 닫고 지금 정비에서 확인한 차번호로 다시 접수해 주세요")
                click(close, awaitNext = true)
                waitNode(3500) { if (isNow(it) && !isSearchPage(it) && addControl(it) != null) it else null }
                    ?: throw Stop("카호스의 지금 정비 화면을 확인해 주세요")
            }
        }
        if (!plateRe.matches(plate)) throw Stop("전체 차량번호를 확인해 주세요")
        val detail = if (modern) registerRepair() else legacyRegistration()
        carText = texts(detail).joinToString(" ")
        if (modern) markInProgress()
        if (modern && km.isNotEmpty()) mileage()
        handleCustomer()
        if (!modern) {
            if (km.isNotEmpty()) mileage()
            finishLegacy()
        } else {
            checked(current())
        }
    }

    /** 전화번호가 같아도 여러 차량이 검색될 수 있다. 직전 플로팅 번호는 자동으로 대입하지 않는다. */
    private fun findByPhone() {
        if (phone.isBlank()) throw Stop("차량번호를 확인해 주세요")
        val edit = searchInput(current()) ?: throw Stop("차량 검색칸을 못 찾음")
        setText(edit, phone)
        fun results(r: Node): Set<String> {
            if (valueOf(searchInput(r)).filter(Char::isDigit) != phone) return emptySet()
            return all(r).filterNot { it.isEditable }.flatMap { plates(it) }.toSet()
        }
        waitNode(4500) { r -> r.takeIf { results(it).isNotEmpty() } }
            ?: throw Stop("전화번호로 차량을 찾지 못했습니다. 번호판을 확인해 주세요")
        sleep(450)
        plate = results(current()).singleOrNull()
            ?: throw Stop("차량이 여러 대이거나 결과가 바뀌었습니다. 전체 차량번호를 입력해 주세요")
        say("전화번호로 찾은 차: $plate")
    }

    /** 구버전은 이력 행을 건드리지 않고 별도 신규 등록 동작만 누른다. */
    private fun legacyRegistration(): Node {
        val edit = waitNode(5000) { searchInput(it) } ?: throw Stop("검색칸을 못 찾음")
        setText(edit, plate)
        fun register(r: Node) = one(r, "등록하기", "신규 등록하기", "신규 정비 등록")
        waitNode(8000) { register(it) } ?: throw Stop("'등록하기' 버튼이 안 나타남")
        fun history(r: Node) = all(r).any { n ->
            !n.isEditable && labels(n).none { it.contains("신규등록") || it.contains('"') } && plate in plates(n)
        }
        waitNode(2000) { r -> if (hasText(r, "검색 결과가 없") || history(r)) r else null }
        val results = current()
        if (all(results).filterNot { it.isEditable }.any { n -> plates(n).any { it != plate } })
            throw Stop("조회된 차량이 여러 대이거나 다른 번호입니다. 전체 차량번호를 확인해 주세요")
        if (norm(valueOf(searchInput(results))) != plate) throw Stop("검색한 차량번호가 바뀌었습니다")
        hasHistory = history(results) && !hasText(results, "검색 결과가 없")
        val reg = register(results) ?: throw Stop("신규 정비 등록 버튼을 다시 확인해 주세요")
        say(if (hasHistory) "$plate 재방문 차량 — 새 정비로 등록" else "$plate 신규 차량 — 새로 등록")
        click(reg, awaitNext = true, register = true)
        registered = true
        return waitNode(10000) { r ->
            if (exact(r, "입고완료") != null || exact(r, "고객 등록") != null) checked(r) else null
        } ?: throw Stop("새 정비 화면이 안 열림")
    }

    /** 지금 정비의 차량 선택기에서만 차량 행을 누른다. 과거 정비/출고 이력 목록을 누르지 않는다. */
    private fun registerRepair(): Node {
        val home = current()
        if (!confirmedHome(home)) throw Stop("지금 정비 목록인지 확인해 주세요.")
        if (all(home).any { !it.isEditable && plate in plates(it) })
            throw Stop("지금 정비 목록에 같은 차량이 보입니다. 기존 정비를 먼저 확인해 주세요.")
        click(addControl(home) ?: throw Stop("지금 정비의 + 버튼을 확인해 주세요"), awaitNext = true)
        val choice = waitNode(4000) { one(it, "차량번호 입력해서 등록", "차량번호 입력하여 등록", "차량번호로 등록") }
            ?: throw Stop("차량번호 입력해서 등록 버튼을 찾지 못했습니다")
        click(choice, awaitNext = true)
        val input = waitNode(4000) { searchInput(it) } ?: throw Stop("차량번호 입력칸을 못 찾음")
        setText(input, plate)
        waitNode(6000) { r -> vehicleRow(r)?.first } ?: throw Stop("전체 번호가 일치하는 차량 또는 새 차량 행을 찾지 못함")
        sleep(450)
        val (row, returning) = vehicleRow(current()) ?: throw Stop("차량 검색 결과가 바뀌었습니다")
        hasHistory = returning
        click(row, awaitNext = true)
        val register = waitNode(5000) { r ->
            val btn = one(r, "정비 등록", "정비 등록하기") ?: return@waitNode null
            checked(r)
            btn
        } ?: throw Stop("차량번호와 정비 등록 버튼을 확인해 주세요")
        click(register, awaitNext = true, register = true)
        registered = true
        return waitNode(9000) { r ->
            if (one(r, "정비 등록", "정비 등록하기") == null && (status(r) != null || inProgress(r))) checked(r) else null
        } ?: throw Stop("정비 등록 결과 미확인. 중복 등록 전에 지금 정비를 확인해 주세요")
    }

    private fun vehicleRow(r: Node): Pair<Node, Boolean>? {
        if (norm(valueOf(searchInput(r))) != plate) return null
        if (hasText(r, "정비 이력") || hasText(r, "출고 이력") || hasText(r, "이전 정비"))
            throw Stop("차량 선택 목록 대신 정비 이력이 보여 중단했습니다")
        val candidates = all(r).filterNot { it.isEditable }.filter { n ->
            plate in plates(n) || labels(n).any { it == "새차량" || it == "새차량등록" }
        }.mapNotNull { clickable(it) }.filterNot { it.isEditable }.distinctBy { bounds(it) }
        val hits = candidates.filter { row ->
            val nodes = all(row)
            nodes.none { it.isEditable } && nodes.flatMap { plates(it) }.toSet() == setOf(plate) &&
                nodes.none { n -> labels(n).any { it.contains("새차량") || it.contains("이력") || it.contains("출고") || it.contains("정비") } }
        }
        if (hits.size > 1) throw Stop("같은 번호의 차량 행이 여러 개입니다. 직접 선택해 주세요")
        if (hits.size == 1) return hits.single() to true
        val fresh = candidates.filter { row ->
            val nodes = all(row)
            nodes.none { it.isEditable } && nodes.any { n -> labels(n).any { it.contains("새차량") } } &&
                nodes.flatMap { plates(it) }.all { it == plate }
        }
        if (fresh.size > 1) throw Stop("새 차량 행이 여러 개입니다")
        if (fresh.isNotEmpty() && all(r).any { !it.isEditable && plates(it).any { p -> p != plate } })
            throw Stop("다른 차량이 함께 표시됩니다. 차량번호를 확인해 주세요")
        return fresh.singleOrNull()?.let { it to false }
    }

    private fun status(r: Node) = one(r, "대기", "정비 대기", "대기중", "입고 대기")
    private fun inProgress(r: Node) = all(r).any { n ->
        !n.isEditable && labels(n).any { it == "진행중" || it == "정비진행중" }
    } && status(r) == null && exact(r, "출고완료") == null && exact(r, "출고") == null

    private fun markInProgress() {
        val detail = checked(current())
        if (!inProgress(detail)) {
            val waiting = status(detail) ?: throw Stop("정비 상태가 대기가 아닙니다. 직접 확인해 주세요")
            click(waiting, awaitNext = true)
            val next = waitNode(3500) { r ->
                checked(r, requirePlate = false)
                one(r, "진행중", "정비 진행중")
            } ?: throw Stop("진행중 상태를 찾지 못했습니다")
            click(next, awaitNext = true)
        }
        waitNode(6500) { r -> if (inProgress(r) && onTarget(r)) r else null }
            ?: throw Stop("진행중 전환을 확인할 수 없습니다. 지금 정비에서 상태를 확인해 주세요")
        say("$plate 진행중 상태 확인")
    }

    private fun handleCustomer() {
        if (phone.isEmpty()) phone = fromContacts(carText)
        if (phone.isEmpty()) { say("$plate 전화번호를 안 찍었고 연락처에도 없어 고객 등록은 건너뜀"); return }
        val initial = checked(current())
        if (exact(initial, "고객 정보") == null && exact(initial, "고객 등록") == null) {
            val tab = one(initial, "고객", "고객 관리")
            if (tab != null && !tab.isSelected) click(tab)
        }
        scrollToText("고객 정보")
        val screen = checked(current(), requirePlate = false)
        when {
            customerHasNoPhone() && !hasText(screen, "미등록") -> addPhoneToExisting()
            hasText(screen, "미등록") || one(screen, "고객 추가", "고객 등록하기", "고객 연결") != null ||
                (modern && exact(screen, "고객 등록") != null && all(screen).none { phones(it).isNotEmpty() }) ->
                customer(carText, hasHistory)
            else -> say("$plate 기존 고객 정보는 그대로 둡니다")
        }
        val after = checked(current(), requirePlate = false)
        val numbers = all(after).filterNot { it.isEditable }.flatMap { phones(it) }.toSet()
        if (numbers.isNotEmpty() && numbers != setOf(phone)) throw Stop("차량의 고객 연락처가 다르거나 여러 개입니다. 확인해 주세요")
        if (numbers.isEmpty()) {
            warn += "\n고객 전화번호를 화면에서 확인하지 못했습니다. 연락처 자동 저장은 건너뜁니다."
            phone = ""
        }
    }

    private fun finishLegacy() {
        var done = exact(root(), "입고완료")
        if (done == null && root()?.let { detail(it) } == null)
            done = waitNode(2000) { r -> exact(r, "입고완료") }
        for (i in 0 until 6) {
            if (done != null) break
            all(current()).firstOrNull { it.isScrollable }?.let { act(it, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
            sleep(350)
            done = exact(root(), "입고완료")
        }
        val r = checked(current())
        click(exact(r, "입고완료") ?: throw Stop("'입고완료' 버튼을 못 찾음"), awaitNext = true)
        var confirmed = false
        val result = waitNode(6500) { a ->
            if (hasText(a, "실패") || hasText(a, "오류")) throw Stop("카호스가 입고 오류를 표시했습니다")
            val returned = searchBar(a) != null && (hasText(a, "의뢰일 기준") || hasText(a, "진행상태"))
            if (confirmed && returned && exact(a, "입고완료") == null) return@waitNode a
            if (onTarget(a) && (inProgress(a) || hasText(a, "입고가 완료되었습니다"))) return@waitNode a
            if (!confirmed && !hasText(a, "출고") && hasText(a, "입고완료")) {
                val approve = exact(a, "입고완료하기") ?: if (hasText(a, "하시겠") || hasText(a, "할까요")) exact(a, "확인") else null
                if (approve != null) {
                    checked(a, requirePlate = false)
                    click(approve)
                    confirmed = true
                }
            }
            null
        }
        if (result == null) throw Stop("입고 완료를 확인하지 못했습니다. 재시도 전에 지금 정비를 확인해 주세요")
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
        if (!plateRe.matches(plate)) throw Stop("정보를 수정할 차량 전체 번호가 필요합니다")
        hasHistory = true
        say("$plate 카호스에 정보 추가 중…")
        val r = waitNode(5000) { r ->
            if (onTarget(r) && detail(r) != null && !isSearchPage(r)) {
                if (all(r).any { n -> labels(n).any { t -> t in setOf("출고완료", "출고됨", "정비완료", "출고이력") ||
                            (t == "정비이력" && (n.isSelected || clickable(n) == null)) } })
                    throw Stop("출고·완료·과거 정비 화면에서는 정보를 수정하지 않습니다")
                checked(r)
            } else null
        } ?: throw Stop("수정할 차량 상세 화면에서 차량번호를 확인해 주세요")
        modern = inProgress(r) || status(r) != null
        carText = texts(r).joinToString(" ")
        if (km.isNotEmpty()) mileage()
        handleCustomer()
    }

    /** 보이는 안내 문구 또는 맞닿은 라벨로 필드를 찾는다. 순서만으로 값을 쓰지 않는다. */
    private fun fieldUnder(r: Node, label: String): Node? {
        val keys = when (label) {
            "이름" -> listOf("이름", "고객명", "고객이름", "성명", "거래처명")
            "전화번호" -> listOf("전화번호", "휴대폰번호", "휴대전화번호", "연락처", "휴대폰", "핸드폰번호")
            "주행거리" -> listOf("주행거리", "누적주행거리", "현재주행거리", "입고주행거리")
            else -> listOf(norm(label))
        }
        fun fit(t: String) = keys.any { t.startsWith(it) } && !t.contains("검색") && !t.contains("가능")
        val edits = editables(r)
        val direct = edits.filter { hintsOf(it).any(::fit) }
        if (direct.isNotEmpty()) return direct.singleOrNull()
        val fieldLabels = all(r).filter { !it.isEditable && labels(it).any(::fit) }
        for (key in keys) {
            val matches = fieldLabels.filter { n -> labels(n).any { it.startsWith(key) } }
            if (matches.size > 1) return null
            val lab = matches.singleOrNull() ?: continue
            val box = bounds(lab)
            val options = edits.filter { n ->
                val b = bounds(n)
                val side = b.left >= box.right && b.top < box.bottom && b.bottom > box.top
                val below = b.top >= box.bottom - 10 && b.top - box.bottom < maxOf(160, box.height() * 2) &&
                    b.left < box.right && b.right > box.left
                (side || below) && hintsOf(n).all { it in setOf("입력", "숫자만", "숫자만입력", "0", "km", "㎞", "직접입력") }
            }.sortedBy { kotlin.math.abs(bounds(it).centerY() - box.centerY()) }
            val n = options.firstOrNull() ?: continue
            if (options.size > 1 && bounds(n).centerY() == bounds(options[1]).centerY()) return null
            return n
        }
        return null
    }

    /** 입력칸의 안내 글들 (띄어쓰기 뺌). 글자가 비어 안내 글이 보이는 칸이면 그 글도 */
    private fun hintsOf(n: AccessibilityNodeInfo): List<String> {
        val out = listOfNotNull(n.hintText, n.contentDescription).map { it.toString() }.toMutableList()
        if (n.isShowingHintText) n.text?.let { out.add(it.toString()) }
        return out.map { norm(it) }.filter { it.isNotEmpty() }
    }

    /** 입력칸에 지금 들어 있는 글 (안내 글만 보이면 빈칸) */
    private fun valueOf(n: AccessibilityNodeInfo?): String =
        if (n == null || n.isShowingHintText) "" else n.text?.toString()?.trim().orEmpty()

    /** 저장은 한 번만 누른다. 화면 이동이 늦어도 이전 좌표로 다시 누르지 않는다. */
    private fun clickBottom(text: String, expectedName: String, stillHere: (Node) -> Boolean) {
        editables(current()).forEach { act(it, AccessibilityNodeInfo.ACTION_CLEAR_FOCUS) }
        sleep(250)
        val r = checked(current(), requirePlate = false)
        if (valueOf(fieldUnder(r, "전화번호")).filter(Char::isDigit) != phone ||
            valueOf(fieldUnder(r, "이름")) != expectedName)
            throw Stop("저장 직전에 고객 정보가 바뀌었습니다")
        val btn = exact(r, text) ?: throw Stop("'$text' 버튼을 못 찾음")
        click(btn)
        waitNode(5000) { r2 -> r2.takeUnless(stillHere) } ?: throw Stop("고객 저장을 확인하지 못했습니다")
    }

    private val nowTitle = Regex("""지금정비(?:[·:]?(?:[0-9]+건?|[(][0-9]+건?[)]))?""")
    private fun isNow(r: Node) = all(r).any { n -> labels(n).any(nowTitle::matches) }

    // 다른 탭에도 같은 + 버튼이 있을 수 있다. 클릭 가능한 탭은 선택 여부가 확인돼야 한다.
    private fun confirmedHome(r: Node): Boolean {
        val nodes = all(r)
        val titles = nodes.filter { n -> labels(n).any(nowTitle::matches) }
        if (titles.isEmpty() || nodes.any { n -> (n.isEditable && n.isEnabled) ||
            labels(n).any { it in setOf("차량정보","입고완료","고객정보","작업정보","정비이력상세",
                "차량번호입력해서등록","정비등록하기","저장","취소","삭제","출고완료하기") } }) return false
        return titles.any { n ->
            val tab = clickable(n)
            tab == null || n.isSelected || n.isChecked || tab.isSelected || tab.isChecked
        }
    }

    private fun addControl(r: Node): Node? {
        val candidates = all(r).filter { n ->
            val id = n.viewIdResourceName?.substringAfterLast('/')
            n.isEnabled && !n.isEditable && (labels(n).any { it in setOf("+", "＋", "추가", "정비추가", "새정비등록", "정비등록", "등록추가", "정비등록추가") } ||
                id in setOf("fab_add_repair", "add_repair_order"))
        }.mapNotNull { clickable(it) }.distinctBy { bounds(it) }
        return candidates.singleOrNull()
    }

    /** 카메라가 사라지는 동안 기다릴 뿐, 앱 재실행·전역 뒤로가기·좌표 탭은 하지 않는다. */
    private fun goHomeAndOpenSearch(): Boolean {
        val start = dev.now()
        var firstVisible: Long? = null
        var selectedTab = false
        var nowShown = false
        while (dev.now() - start < 5000L) {
            val r = root()
            if (r == null) {
                if (firstVisible != null && dev.now() - firstVisible > 1800L) break
                sleep(90)
                continue
            }
            rejectConflict(r)
            if (firstVisible == null) firstVisible = dev.now()
            val nodes = all(r)
            val editors = nodes.filter { it.isEditable && it.isEnabled }
            val now = nodes.filter { n -> labels(n).any(nowTitle::matches) }
            nowShown = now.isNotEmpty()
            if (editors.isNotEmpty()) {
                if (isSearchPage(r) && !nowShown) return false
                if (editors.any { valueOf(it).isNotBlank() && !it.isShowingHintText })
                    throw Stop("입력 중인 내용을 유지했습니다. 지금 정비 목록에서 접수해 주세요.")
            }
            val hasForm = nodes.any { n -> labels(n).any { it in setOf("차량번호입력해서등록","정비등록하기","저장","취소","삭제","출고완료하기") } }
            if (nowShown && !hasForm && editors.isEmpty()) {
                val tab = now.singleOrNull()?.let(::clickable)
                val active = now.any { it.isSelected || it.isChecked } || tab?.isSelected == true || tab?.isChecked == true
                val add = addControl(r)
                if (add != null && confirmedHome(r)) {
                    if (plate.isNotBlank() && nodes.any { n -> !n.isEditable && plate in plates(n) })
                        throw Stop("지금 정비 목록에 같은 차량이 보입니다. 기존 정비를 먼저 확인해 주세요.")
                    return true
                }
                if (!active && !selectedTab && tab != null && dev.now() - firstVisible >= 300L) {
                    selectedTab = true
                    click(tab, awaitNext = true)
                    firstVisible = dev.now()
                    continue
                }
            }
            if (!nowShown && !hasForm && !selectedTab) {
                if (isSearchPage(r)) return false
                val bar = searchBar(r)
                if (bar != null && (hasText(r, "의뢰일 기준") || hasText(r, "최근") || hasText(r, "진행상태"))) {
                    click(bar, awaitNext = true)
                    waitNode(4000) { if (isSearchPage(it)) it else null } ?: throw Stop("검색 화면이 안 열림")
                    return false
                }
            }
            if (dev.now() - firstVisible >= 1800L) break
            sleep(100)
        }
        throw Stop(when {
            firstVisible == null -> "카호스 화면이 보이지 않습니다. 지금 정비에서 플로팅 카메라를 열어 주세요."
            nowShown -> "지금 정비의 + 버튼을 구분하지 못했습니다. 목록과 버튼을 확인해 주세요."
            else -> "현재 화면을 유지했습니다. 카호스의 지금 정비 목록에서 접수해 주세요."
        })
    }

    /** 고객 목록의 등록 동작과 고객 정보 수정 동작을 분리한다. */
    private fun addPhoneToExisting() {
        val r = checked(current(), requirePlate = false)
        val btn = one(r, "고객 등록", "고객 수정", "고객 정보 수정", "고객 편집")
            ?: throw Stop("고객 정보 수정 버튼을 확인해 주세요")
        click(btn)
        val form = waitNode(5000) { if (isCustomerForm(it)) it else null }
            ?: throw Stop("고객 정보 수정 화면이 아닙니다")
        checked(form, requirePlate = false)
        val originalName = valueOf(fieldUnder(form, "이름"))
        val field = fieldUnder(form, "전화번호") ?: throw Stop("전화번호 칸을 확인해 주세요")
        if (valueOf(field).filter(Char::isDigit).isNotEmpty()) throw Stop("기존 연락처가 있어 덮어쓰지 않았습니다")
        setField("전화번호", phone, digits = true)
        saveCustomer(originalName)
        waitForCustomer()
    }

    private fun customerHasNoPhone(): Boolean {
        val texts = texts(current()).map { norm(it) }
        return texts.withIndex().any { (i, t) ->
            t in setOf("전화번호", "휴대폰번호", "휴대전화번호", "연락처") &&
                texts.getOrNull(i + 1) in setOf("-", "없음", "미입력")
        }
    }

    private fun customer(snippet: String, returning: Boolean) {
        val link = one(checked(current(), requirePlate = false), "고객 등록", "고객 추가", "고객 연결", "고객 등록하기")
            ?: exact(current(), "고객 미등록") ?: throw Stop("고객 등록 버튼을 확인해 주세요")
        click(link, awaitNext = true)
        val search = waitNode(5000) { r ->
            val field = searchInput(r, customer = true)
            if (one(r, "신규 고객 추가", "신규 고객 등록", "새 고객 추가") != null ||
                field != null && hintsOf(field).any { it.contains("검색") }) field else null
        } ?: throw Stop("고객 검색칸을 못 찾음")
        fun noResults(t: String) = t.contains("검색결과가없") || t.contains("검색결과없음")
        // 검색어가 없는 안내는 첫 검색 전에 이미 보이던 문구라면 새 응답으로 간주하지 않는다.
        val hadEmptyMessage = all(current()).any { !it.isEditable && labels(it).any(::noResults) }
        setText(search, phone)
        say("$plate 카호스 고객 찾는 중…")
        fun hits(r: Node, byPhone: Boolean): List<Node> {
            val input = searchInput(r, customer = true) ?: return emptyList()
            val expected = if (byPhone) phone else plate.takeLast(4)
            if (valueOf(input).filter(Char::isDigit) != expected) return emptyList()
            val bottom = bounds(input).bottom
            val rows = all(r).filter { n ->
                !n.isEditable && bounds(n).top >= bottom - 5 &&
                    labels(n).none { t -> listOf("신규","추가","검색","등록","\"","'").any { t.contains(it) } } &&
                    (if (byPhone) phone in phones(n) else labels(n).any { it.endsWith(expected) && phones(n).isEmpty() })
            }.mapNotNull { clickable(it) }.distinctBy { bounds(it) }
            if (rows.size > 1) throw Stop("일치하는 고객이 여러 명입니다. 직접 확인해 주세요")
            return rows
        }
        // 단순히 '신규 고객 추가'가 보이거나 시간만 지났을 때는 신규 고객으로 처리하지 않는다.
        fun missing(r: Node, query: String, byPhone: Boolean): Boolean {
            val input = searchInput(r, customer = true) ?: return false
            if (valueOf(input).filter(Char::isDigit) != query) return false
            var empty = false
            var quotedAdd = false
            for (n in all(r)) {
                if (n.isEditable) continue
                for (t in labels(n)) {
                    if (t.contains("검색중") || t.contains("조회중") || t.contains("불러오는중")) return false
                    val absent = noResults(t)
                    val add = t.endsWith("신규등록") || t.endsWith("신규고객으로추가")
                    if (!absent && !add) {
                        if (phones(n).isNotEmpty() || (!byPhone && t.endsWith(query))) return false
                        continue
                    }
                    val digits = t.filter(Char::isDigit)
                    if (digits.isNotEmpty() && digits != query) return false
                    if (absent && (digits == query || byPhone && !hadEmptyMessage)) empty = true
                    if (add && digits == query) quotedAdd = true
                }
            }
            // 재방문 차량의 두 번째 검색에는 앞선 전화번호 검색의 결과가 남아 있을 수 있다.
            return if (quotedAdd) newCustomerRow(r, query) != null else empty
        }
        fun match(byPhone: Boolean): Node? {
            val query = if (byPhone) phone else plate.takeLast(4)
            var first: Rect? = null
            waitNode(2500) { r ->
                val hit = hits(r, byPhone).singleOrNull()
                first = hit?.let { bounds(it) }
                if (hit != null || missing(r, query, byPhone)) r else null
            } ?: throw Stop("고객 검색 결과를 확인할 수 없어 등록하지 않았습니다")
            sleep(350)
            val fresh = current()
            val row = hits(fresh, byPhone).singleOrNull()
            if (row == null) {
                if (first == null && missing(fresh, query, byPhone)) return null
                throw Stop("고객 검색 결과가 바뀌었습니다. 직접 확인해 주세요")
            }
            if (first != bounds(row)) throw Stop("고객 검색 결과가 바뀌었습니다. 직접 확인해 주세요")
            val rowNodes = all(row)
            val rowPlates = rowNodes.flatMap { plates(it) }.toSet()
            val rowPhones = rowNodes.flatMap { phones(it) }.toSet()
            if (rowPlates.any { it != plate } || rowPhones.any { it != phone }) throw Stop("고객 정보가 일치하지 않습니다")
            if (!byPhone && rowPlates != setOf(plate) && rowPhones != setOf(phone)) {
                val expected = norm(CarName.contactName(snippet, plate))
                if (expected.isEmpty() || rowNodes.none { expected in labels(it) })
                    throw Stop("차번호 뒤 4자리만 일치합니다. 고객을 직접 확인해 주세요")
            }
            return row
        }
        var row = match(true)
        var query = phone
        if (row == null && returning) {
            query = plate.takeLast(4)
            setText(searchInput(current(), customer = true) ?: throw Stop("고객 검색칸이 바뀌었습니다"), query)
            row = match(false)
        }
        if (row != null) {
            say("$plate 기존 고객 연결")
            click(row)
        } else {
            val r = checked(current(), requirePlate = false)
            val byPhone = query == phone
            if (hits(r, byPhone).isNotEmpty() || !missing(r, query, byPhone))
                throw Stop("등록 직전 고객 검색 결과가 바뀌었습니다")
            val add = newCustomerRow(r, query) ?: if (hasText(r, "검색 결과가 없") || hasText(r, "검색 결과 없음"))
                one(r, "신규 고객 추가", "신규 고객 등록", "새 고객 추가") else null
            click(add ?: throw Stop("신규 고객인지 확인할 수 없어 등록하지 않았습니다"))
            say("$plate 새 고객 등록 화면 여는 중…")
            waitNode(6000) { if (isCustomerForm(it)) it else null } ?: throw Stop("신규 고객 화면이 안 열림")
            fillNewCustomer(snippet)
        }
        waitForCustomer()
        if (customerHasNoPhone()) addPhoneToExisting()
    }

    private fun waitForCustomer() {
        waitNode(10000) { r ->
            if (hasText(r, "기존 고객 정보 수정") && (hasText(r, "새 고객으로 등록") || hasText(r, "신규 고객으로 등록")))
                throw Stop("기존 고객 수정 여부를 직접 확인해 주세요")
            if (isCustomerForm(r) || !onTarget(r)) null else detail(r)
        } ?: throw Stop("고객 저장 후 같은 차량 상세 화면을 확인하지 못했습니다")
        sleep(250)
    }

    private fun newCustomerRow(r: Node, query: String) = all(r).filter { n ->
        !n.isEditable && labels(n).any { t ->
            (t.endsWith("신규등록") || t.endsWith("신규고객으로추가")) && t.filter(Char::isDigit).let { it.isEmpty() || it == query }
        }
    }.mapNotNull { clickable(it) }.distinctBy { bounds(it) }.singleOrNull()

    private fun isCustomerForm(r: Node): Boolean {
        if (editables(r).size < 2) return false
        val name = fieldUnder(r, "이름") ?: return false
        val tel = fieldUnder(r, "전화번호") ?: return false
        return bounds(name) != bounds(tel)
    }

    private fun saveCustomer(expectedName: String) {
        val r = checked(current(), requirePlate = false)
        if (valueOf(fieldUnder(r, "전화번호")).filter(Char::isDigit) != phone)
            throw Stop("전화번호 입력을 다시 확인해 주세요")
        val label = listOf("고객 저장", "저장", "등록", "고객 등록").firstOrNull { exact(r, it) != null }
            ?: throw Stop("고객 저장 버튼을 찾지 못했습니다")
        clickBottom(label, expectedName) { isCustomerForm(it) && !hasText(it, "기존 고객 정보 수정") }
    }

    /** 신규 고객 화면 채우고 등록: 이름 = 차종+뒤4자리, 전화번호 */
    private fun fillNewCustomer(snippet: String) {
        val name = CarName.contactName(snippet, plate) ?: plate
        say("$plate 새 고객 입력 중…")
        // 카호스가 검색어(전화번호·뒤4자리 '0765')를 이름 칸에 조금 늦게 채워 넣으므로, 그게 끝난 뒤에 덮어씀
        sleep(700)
        setField("이름", name, digits = false)
        setField("전화번호", phone, digits = true)
        // 마지막으로 두 칸이 그대로인지 다시 확인 (카호스가 뒤늦게 이름 칸을 바꾸는 경우·전화번호가 이름 칸에 들어가는 일 방지)
        sleep(300)
        if (valueOf(root()?.let { fieldUnder(it, "이름") }) != name) setField("이름", name, digits = false)
        if (valueOf(root()?.let { fieldUnder(it, "전화번호") }).filter(Char::isDigit) != phone) setField("전화번호", phone, digits = true)
        if (valueOf(root()?.let { fieldUnder(it, "이름") }) != name) throw Stop("이름 칸이 '$name' 로 안 바뀜 (${fieldsSummary()})")
        saveCustomer(name)
    }

    /** 별도 팝업의 이름 붙은 칸만 수정한다. 메모나 주행가능거리는 선택하지 않는다. */
    private fun mileage() {
        val kmPretty = km.reversed().chunked(3).joinToString(",").reversed()
        var link: Node? = null
        for (i in 0 until 6) {
            val r = checked(current(), requirePlate = (i == 0))
            link = mileageLink(r)
            if (link != null) break
            if (modern) break
            scrollDown(r)
            sleep(350)
        }
        if (link == null) {
            warn += "\n⚠ 주행거리 ${kmPretty}km 는 못 넣었습니다. 직접 넣어 주세요."
            say("⚠ 주행거리 칸을 찾지 못했습니다")
            return
        }
        if (strings(link).any { it.filter(Char::isDigit) == km }) return
        click(link, awaitNext = true)
        val field = waitNode(5000) { fieldUnder(checked(it, requirePlate = false), "주행거리") }
            ?: throw Stop("주행거리 입력칸을 구분할 수 없습니다")
        if (valueOf(field).filter(Char::isDigit) != km) setField("주행거리", km, digits = true)
        val dialog = checked(current(), requirePlate = false)
        val edit = fieldUnder(dialog, "주행거리") ?: throw Stop("주행거리 입력칸이 닫혔습니다")
        act(edit, AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        sleep(250)
        val r = checked(current(), requirePlate = false)
        if (valueOf(fieldUnder(r, "주행거리")).filter(Char::isDigit) != km) throw Stop("주행거리 입력값을 확인해 주세요")
        val save = one(r, "주행거리 저장", "저장", "저장하기") ?: one(r, "확인", "완료", "입력")
            ?: throw Stop("주행거리 저장 버튼을 찾지 못했습니다")
        click(save, awaitNext = true)
        val after = waitNode(6000) { a ->
            if (onTarget(a) && fieldUnder(a, "주행거리") == null) detail(a) else null
        } ?: throw Stop("주행거리 저장 후 같은 차량을 확인할 수 없습니다")
        val shown = mileageLink(after)?.let { n -> strings(n).any { it.filter(Char::isDigit) == km } } == true
        if (shown) say("$plate 주행거리 ${kmPretty}km 확인")
        else warn += "\n주행거리 ${kmPretty}km 저장 결과는 카호스에서 확인해 주세요."
    }

    private fun mileageLink(r: Node): Node? {
        one(r, "주행거리 입력", "주행거리 수정", "주행거리 등록", "누적 주행거리 입력")?.let { return it }
        val nodes = all(r).filter { !it.isEditable }
        val label = nodes.singleOrNull { n -> labels(n).any { t ->
            listOf("주행거리", "누적주행거리", "현재주행거리", "입고주행거리").any { t.startsWith(it) } &&
                !t.contains("가능") && !t.contains("이전")
        } } ?: return null
        if (clickable(label) != null) return label
        val box = bounds(label)
        val distance = Regex("^(?:[\\d,.]+(?:km|KM|㎞)?|-|입력)$")
        return nodes.filter { n -> clickable(n) != null && labels(n).any { distance.matches(it) } }
            .filter { n ->
                val b = bounds(n)
                (b.top < box.bottom && b.bottom > box.top && b.left >= box.right) ||
                    (b.top >= box.bottom && b.top - box.bottom < 150 && b.left < box.right && b.right > box.left)
            }.singleOrNull()
    }

    // ───────── 화면 판별 ─────────

    private val spaces = Regex("[\\s\\u00a0\\u200b\\ufeff]+")
    private val plateRe = Regex("(?<!\\d)(?:서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충북|충남|전북|전남|경북|경남|제주)?\\d{2,3}[가-힣]\\d{4}(?!\\d)")
    private val phoneRe = Regex("(?<!\\d)0(?:1[016789]|2|[3-6][1-5]|70)[- .]?\\d{3,4}[- .]?\\d{4}(?!\\d)")
    private fun norm(x: CharSequence?) = x?.toString()?.replace(spaces, "").orEmpty()
    private fun strings(n: Node) = listOfNotNull(n.text, n.contentDescription).map { it.toString() }.distinct()
    private fun labels(n: Node) = strings(n).map { norm(it).removeSuffix(",버튼") }.filter { it.isNotBlank() }
    private fun plates(n: Node) = strings(n).flatMap { t ->
        plateRe.findAll(norm(t)).map { it.value }.toList()
    }.toSet()
    private fun phones(n: Node) = strings(n).flatMap { t ->
        phoneRe.findAll(t).map { m -> m.value.filter(Char::isDigit) }.toList()
    }.toSet()
    private fun bounds(n: Node) = Rect().also { n.getBoundsInScreen(it) }

    private fun clickable(n: Node): Node? {
        var parent: Node? = n
        repeat(5) {
            val item = parent ?: return null
            if (item.packageName?.toString() != pkg || item.isPassword || !item.isEnabled || !item.isVisibleToUser || item.isScrollable) return null
            if (item.isClickable) return item
            parent = item.parent
        }
        return null
    }

    private fun one(r: Node?, vararg aliases: String): Node? {
        if (r == null) return null
        val names = aliases.map { norm(it) }.toSet()
        val matches = all(r).filter { n -> !n.isEditable && n.isEnabled && labels(n).any { it in names } }
        if (matches.size <= 1) return matches.firstOrNull()
        val candidates = matches.mapNotNull { clickable(it) }.distinctBy { bounds(it) }
        if (candidates.size > 1) throw Stop("'${aliases[0]}' 버튼이 여러 개입니다. 직접 확인해 주세요")
        return candidates.singleOrNull()
    }

    private fun searchInput(r: Node, customer: Boolean = false): Node? {
        val fields = editables(r)
        val wanted = if (customer) listOf("고객", "전화번호", "휴대폰", "연락처", "이름") else listOf("차량번호", "차번호", "자동차번호", "번호판")
        val matches = fields.filter { field -> hintsOf(field).any { hint -> wanted.any { hint.contains(it) } } }
        if (matches.isNotEmpty()) return matches.singleOrNull()
        return fields.singleOrNull()?.takeIf { n ->
            val hints = hintsOf(n)
            hints.isEmpty() || hints.any { it.contains("검색") }
        }
    }

    private fun isSearchPage(r: Node) =
        one(r, "검색", "차량 검색", "통합 검색") != null && searchInput(r) != null && !hasText(r, "신규 고객 추가")

    private fun searchBar(r: Node) = all(r).firstOrNull { n ->
        (labels(n) + hintsOf(n)).any { t -> t == "차량검색" || t == "통합검색" ||
            ((t.contains("차량번호") || t.contains("차번호")) && (t.contains("검색") || t.contains("전화번호"))) }
    }

    private fun onTarget(r: Node) = all(r).flatMap { plates(it) }.toSet() == setOf(plate)

    private fun rejectConflict(r: Node) {
        if (texts(r).map { norm(it) }.any { it.contains("기존정비에추가") || it.contains("새정비로등록") ||
                it.contains("미출고정비가있") || it.contains("출고하지않은정비가있") })
            throw Stop("미출고 정비가 있습니다. 새 정비와 기존 정비 중 직접 선택해 주세요")
    }

    private fun checked(r: Node, requirePlate: Boolean = true): Node {
        rejectConflict(r)
        val numbers = all(r).flatMap { plates(it) }.toSet()
        if ((requirePlate || numbers.isNotEmpty()) && numbers != setOf(plate))
            throw Stop("화면의 차량번호가 다르거나 한 대로 확인되지 않습니다")
        if (texts(r).map { norm(it) }.any { it in setOf("정비이력상세","과거정비","이전정비","출고이력","출고완료된정비") })
            throw Stop("과거 정비나 출고 이력은 변경하지 않습니다")
        return r
    }

    // 매니저가 찾은 카호스 앱 외부의 화면은 읽거나 누르지 않는다.
    private fun root(): Node? = if (pkg != CARHOS_PACKAGE) null else try {
        dev.root()?.takeIf { it.packageName?.toString() == pkg }
    } catch (_: Exception) { null }
    private fun current() = root()?.also { rejectConflict(it) } ?: throw Stop("카호스 화면이 바뀌었습니다")

    /** 칸에 동작 하나 (기록에 남김) */
    private fun act(n: AccessibilityNodeInfo, action: Int, args: Bundle? = null, register: Boolean = false): Boolean {
        if (n.packageName?.toString() != pkg || !n.isEnabled || n.isPassword)
            throw Stop("사용 가능한 카호스 입력칸이 아닙니다")
        val idx = trace.screen(current())
        if (register) {
            if (!reservations.markAttempt(plate, owner, dev.now()))
                throw Stop("다른 입고 요청이 있습니다. 지금 정비를 확인해 주세요.")
            // 터치 결과가 실패로 돌아와도 서버 반영 여부는 알 수 없다.
            beforeRegistration = false
        }
        val ok = try { if (args == null) n.performAction(action) else n.performAction(action, args) } catch (_: Exception) { false }
        trace.act(idx, n, action, args, ok)
        return ok
    }

    private fun all(r: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo, d: Int) {
            if (out.size > 3000 || d > 80) return
            if (n.packageName?.toString() != pkg || !n.isVisibleToUser || n.isPassword) return
            out.add(n)
            for (i in 0 until n.childCount) (try { n.getChild(i) } catch (_: Exception) { null })?.let { walk(it, d + 1) }
        }
        walk(r, 0)
        return out
    }

    private fun texts(r: Node) = all(r).flatMap { strings(it) }

    private fun hasText(r: Node?, t: String): Boolean {
        val key = norm(t)
        return r != null && all(r).any { n -> labels(n).any { it.contains(key) } }
    }

    private fun exact(r: Node?, t: String) = one(r, t)

    private fun editables(r: Node) = all(r).filter { it.isEditable && it.isEnabled && !it.isPassword }

    private fun waitNode(ms: Long, find: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val until = dev.now() + ms
        while (dev.now() < until) {
            root()?.let { r -> rejectConflict(r); find(r)?.let { return it } }
            val elapsed = dev.now() - (until - ms)
            sleep(if (elapsed < 400L) 80L else 150L)
        }
        return null
    }

    private fun click(n: Node, awaitNext: Boolean = false, register: Boolean = false) {
        val target = clickable(n) ?: throw Stop("카호스 버튼을 확인할 수 없습니다")
        if (labels(target).any { it.contains("출고") || it.contains("이력") || it.contains("삭제") })
            throw Stop("출고·이력·삭제 작업은 하지 않습니다")
        if (act(target, AccessibilityNodeInfo.ACTION_CLICK, register = register)) {
            // 다음 화면과 입력값을 확인하는 경로는 불필요한 고정 지연을 두지 않는다.
            if (!awaitNext) sleep(300)
            return
        }
        throw Stop("버튼이 반응하지 않습니다. 화면을 확인해 주세요")
    }

    /**
     * 칸 이름에 해당하는 입력칸에 확실히 넣기. 넣을 때마다 다시 읽어서 확인하고, 안 됐으면 다른 방법으로:
     *  1) 그 칸을 눌러 입력 상태로 만든 뒤 글 넣기
     *  2) 다시 읽은 같은 칸으로 포커스를 이동한 뒤 재입력
     *  3) 그 칸 안의 글 모두 선택 → 붙여넣기 (글 넣기가 안 먹히는 칸용)
     * (카호스는 고객 검색에 쓴 전화번호를 새 고객 이름 칸에 미리 채워 두므로, 이름 칸은 반드시 덮어써야 함)
     */
    private fun setField(label: String, value: String, digits: Boolean) {
        fun ok() = valueOf(root()?.let { fieldUnder(it, label) }).let { now ->
            if (digits) now.filter(Char::isDigit) == value else now == value
        }
        for (way in 0 until 3) {
            val r = checked(current(), requirePlate = false)
            val n = fieldUnder(r, label) ?: throw Stop("'$label' 칸을 못 찾음 (${fieldsSummary()})")
            if (way == 0) {
                act(n, AccessibilityNodeInfo.ACTION_CLICK)
            } else {
                act(n, AccessibilityNodeInfo.ACTION_FOCUS)
            }
            sleep(400)
            val n2 = fieldUnder(checked(current(), requirePlate = false), label) ?: throw Stop("입력 대상이 바뀌었습니다")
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
        throw Stop("'$label' 칸에 입력이 안 됨 (${fieldsSummary()})")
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

    /** 입력값을 제외한 필드 안내 */
    private fun fieldsSummary(): String {
        val r = root() ?: return "화면 없음"
        return editables(r).take(4).mapIndexed { i, n ->
            val h = (n.hintText ?: n.contentDescription)?.toString()?.take(10).orEmpty()
            "${i + 1}번 칸${if (h.isNotEmpty()) "($h)" else ""}"
        }.joinToString(", ").ifEmpty { "입력칸 없음" }
    }

    private fun setText(n: AccessibilityNodeInfo, t: String) {
        act(n, AccessibilityNodeInfo.ACTION_FOCUS)
        act(n, AccessibilityNodeInfo.ACTION_CLICK)
        val ok = act(n, AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t)
        })
        if (!ok) throw Stop("검색어 입력 실패")
        sleep(200)
    }

    private fun detail(r: Node): Node? =
        if (exact(r, "입고완료") != null || exact(r, "고객 정보") != null || exact(r, "작업 정보") != null ||
            (exact(r, "고객") != null && exact(r, "차량 정보") != null) ||
            (onTarget(r) && (status(r) != null || inProgress(r)))) r else null

    /** 그 글자가 화면에 보일 때까지 아래로 내림 (최대 5번) */
    private fun scrollToText(t: String) {
        for (i in 0 until 5) {
            val r = root() ?: return
            if (exact(r, t) != null) return
            if (t == "고객 정보" && (hasText(r, "고객 미등록") || hasText(r, "고객 등록") ||
                hasText(r, "고객 추가") || hasText(r, "고객 연결") || all(r).any { phones(it).isNotEmpty() })) return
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
