package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 합성 접근성 화면. 혼동하기 쉬운 버튼·연락처·차량이 나타나면 조작하지 않아야 한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatedIntakeTest {
    private val svc = object : AccessibilityService() {
        override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
        override fun onInterrupt() {}
    }
    private val plate = "123가4567"
    private val phone = "01000000000"
    private val reports = arrayListOf<String>()
    private val saved = arrayListOf<String>()
    private var registrations = 0

    private fun run(fake: FakeCarhos, p: String = plate, tel: String = "", km: String = "", update: Boolean = false) =
        Intake(svc, fake.pkg, p, tel, km, "test.Main", null, update, report = { reports.add(it) },
            finished = { p2, _, _ -> saved.add(p2) },
            onRegistered = { registrations++ }).also { it.dev = fake }.execute()

    private fun flow(returning: Boolean = false) = mutableListOf(
        /*0*/ screen("홈") { text("지금 정비"); text("최근 정비 이력"); icon("+") },
        /*1*/ screen("등록 방법") { icon("차량번호 입력해서 등록"); button("사진 촬영") },
        /*2*/ screen("번호") { edit(hint = "메모"); edit(hint = "차량 번호 입력") },
        /*3*/ screen("차량 선택") {
            edit(value = "123가 4567")
            if (returning) button("123가 4567") else button("새 차량")
        },
        /*4*/ screen("등록 전") { text("123가 4567"); button("정비 등록") },
        /*5*/ screen("정비 상세") { text(plate); button("대기"); text("차량 정보"); button("정비 이력") },
        /*6*/ screen("상태") { text(plate); button("대기"); icon("진행 중"); button("출고 완료") },
        /*7*/ screen("입고 후") { text(plate); button("진행중"); icon("주행 거리"); button("고객"); text("차량 정보") },
        /*8*/ screen("주행거리 팝업") { edit(hint = "메모"); edit(hint = "주행 거리 입력"); button("저장") },
        /*9*/ screen("입고 후") { text(plate); button("진행 중"); text("주행거리 12,345 km"); button("고객"); text("차량 정보") }
    )

    private fun make(s: List<org.json.JSONObject>) = FakeCarhos(s, pkg = "xyz.datium.hos")
        .rule(0, "click", "+", 1)
        .rule(1, "click", "차량번호 입력해서 등록", 2)
        .rule(2, "settext", "입력칸(차량 번호 입력)", 3, plate)
        .rule(3, "click", "새 차량", 4)
        .rule(3, "click", "123가 4567", 4)
        .rule(4, "click", "정비 등록", 5)
        .rule(5, "click", "대기", 6)
        .rule(6, "click", "진행 중", 7)
        .rule(7, "click", "주행 거리", 8)
        .rule(8, "click", "저장", 9)

    @Test fun 지금정비_새차량_상태확인과_주행거리저장() {
        val f = make(flow())
        val result = run(f, km = "12345")
        assertEquals(reports.toString(), "ok", result)
        assertEquals(9, f.current)
        assertTrue(saved.isEmpty())
        assertEquals(1, registrations)
        assertTrue(f.log.none { "메모" in it || "출고" in it || "이력" in it })
        assertTrue(f.log.any { "입력칸(주행 거리 입력)" in it && "12345" in it })
    }

    @Test fun 재방문_번호전체가같은행만사용() {
        val f = make(flow(returning = true))
        val result = run(f)
        assertEquals(reports.toString(), "ok", result)
        assertEquals(7, f.current)
        assertEquals(1, registrations)
        assertTrue(f.log.any { "click '123가 4567'" in it })
    }

    @Test fun 열린차량_정보수정이_성공해도_입고완료신호_없음() {
        val f = FakeCarhos(listOf(flow()[7]), pkg = "xyz.datium.hos")
        assertEquals("ok", run(f, update = true))
        assertEquals(0, registrations)
    }

    @Test fun 서비스가_앱을_열거나_시스템_뒤로가기를_요청할수없음() {
        val actions = Device::class.java.methods.map { it.name }
        assertTrue(actions.none { it == "launch" || it == "back" || it == "tap" })
        val f=make(flow())
        val start=f.now()
        assertEquals("ok",run(f, km="12345"))
        println("BENCH modern ok ms=" + (f.now()-start))
        assertTrue(f.now()-start < 2200L)
        assertEquals(1,registrations)
        assertEquals(1,f.log.count { it.contains("click '정비 등록'") })
    }

    @Test fun 알수없는_첫화면_그대로_두고_등록전_잠금해제() {
        val f=FakeCarhos(listOf(screen("아직 판별 안 되는 홈"){text("불러오는 중")}),pkg="xyz.datium.hos")
        val t=f.now()
        val guard = IntakeReservations()
        val intake=Intake(svc,f.pkg,plate,"","12345",null,null,false,report = {reports.add(it)},
            reservations = guard).also { it.dev=f }
        assertEquals("stop",intake.execute())
        println("BENCH unknown stop ms=" + (f.now()-t))
        assertTrue(f.now()-t in 1500L..2200L)
        assertTrue(f.log.toString(),f.log.isEmpty())
        assertTrue(guard.claim(plate, Any(), f.now()))
        assertTrue(reports.last().contains("등록 전 중단"))
    }

    @Test fun 등록을_눌렀다면_응답_미확인_시_중복방지_유지() {
        val f=make(flow())
        f.rules.removeAll { it.from == 4 }
        val guard = IntakeReservations()
        val intake=Intake(svc,f.pkg,plate,"","",null,null,false,report = {reports.add(it)},
            reservations = guard).also { it.dev=f }
        assertEquals("stop",intake.execute())
        assertEquals(1,f.log.count { it.contains("click '정비 등록'") })
        assertFalse(guard.claim(plate, Any(), f.now()))
        assertTrue(reports.last().contains("이미 눌렀습니다"))
    }

    @Test fun 다른앱_앞에_있으면_누르지않고_대기_후_중단() {
        val f=make(flow())
        val other=FakeCarhos(flow(), pkg="test.other")
        val call=Intake(svc,f.pkg,plate,"","",null,null,false,report = {reports.add(it)})
        call.dev=object:Device by f { override fun root()=other.root() }
        assertEquals("stop",call.execute())
        assertTrue(other.log.isEmpty() && f.log.isEmpty())
        assertTrue(reports.last().contains("카호스 화면이 보이지 않습니다"))
    }

    @Test fun 카메라_닫힌뒤_홈이_늦게_보여도_한번만_접수() {
        val list=flow()
        list[0]=screen("홈"){text("지금 정비 (3건)");icon("정비 추가")}
        val f=make(list).rule(0,"click","정비 추가",1)
        val camera=FakeCarhos(listOf(screen("카메라"){button("새 차 입고 등록")}),pkg="kr.sy.announcer")
        val start=f.now()
        val call=Intake(svc,f.pkg,plate,"","",null,null,false,report = {reports.add(it)})
        call.dev=object:Device by f {
            override fun root() = if(f.now()-start<800) camera.root() else f.root()
        }
        assertEquals(reports.toString(),"ok",call.execute())
        assertTrue(camera.log.isEmpty())
        assertEquals(1,f.log.count { it.contains("click '정비 등록'") })
    }

    @Test fun 카호스_내부의_지금정비_탭만_한번_누름() {
        val s=flow()
        s.add(screen("다른 탭"){button("지금 정비");button("고객 관리");icon("+")})
        val f=FakeCarhos(s,start=10,pkg="xyz.datium.hos").rule(10,"click","지금 정비",0)
        f.rules.addAll(make(s).rules)
        assertEquals("ok",run(f))
        assertEquals(1,f.log.count { it.contains("click '지금 정비'") })
    }

    @Test fun 이미_목록에_보이는_차나_입력중_화면은_건드리지않음() {
        for (home in listOf(
            screen("같은 차량"){text("지금 정비");text(plate);icon("+")},
            screen("편집"){button("지금 정비");edit(value="메모 내용");icon("+")},
            screen("버튼 중복"){text("지금 정비");icon("+");icon("+")},
            screen("상세"){text("지금 정비");text("차량 정보");button("정비 등록")}
        )) {
            val f=FakeCarhos(listOf(home),pkg="xyz.datium.hos")
            assertEquals("stop",run(f))
            assertTrue(f.log.toString(),f.log.isEmpty())
        }
    }

    @Test fun 타차량_끝번호일치해도선택하지않음() {
        val s = flow()
        s[3] = screen("차량 선택") { edit(value = plate); button("99나4567") }
        val f = make(s)
        assertEquals("stop", run(f))
        assertTrue(f.log.none { "[화면 3] click" in it })
    }

    @Test fun 같은번호행이여럿이면선택금지() {
        val s = flow()
        s[3] = screen("중복") { edit(value = plate); button("123가 4567"); button("123가4567") }
        val f = make(s)
        assertEquals("stop", run(f))
        assertTrue(f.log.none { "[화면 3] click" in it })
    }

    @Test fun 이전정비행을차량으로선택하지않음() {
        val s = flow()
        s[3] = screen("이력") { edit(value = plate); text("정비 이력"); button("123가 4567") }
        val f = make(s)
        assertEquals("stop", run(f))
        assertTrue(f.log.none { "[화면 3] click" in it })
    }

    @Test fun 선택후차량이바뀌면등록버튼금지() {
        val s = flow()
        s[4] = screen("잘못된 상세") { text("99나4567"); button("정비 등록") }
        val f = make(s)
        assertEquals("stop", run(f))
        assertTrue(f.log.none { "click '정비 등록'" in it })
    }

    @Test fun 미출고분기는직접선택() {
        val s = flow()
        s[5] = screen("미출고") { text(plate); button("새 정비로 등록"); button("기존 정비에 추가") }
        val f = make(s)
        assertEquals("stop", run(f, tel = phone))
        assertTrue(f.log.none { "[화면 5] click" in it })
        assertTrue(saved.isEmpty())
    }

    @Test fun 진행중상태가확인되지않으면완료아님() {
        val s = flow()
        s[7] = screen("대기 유지") { text(plate); button("대기"); icon("주행 거리") }
        val f = make(s)
        assertEquals("stop", run(f, tel = phone, km = "12345"))
        assertEquals(0, registrations)
        assertTrue(f.log.none { "[화면 7] click" in it })
        assertTrue(saved.isEmpty())
    }

    @Test fun 고객탭_고객명보다연락처가먼저인화면() {
        val s = flow()
        s += screen("고객 탭") { text(plate); text("고객 정보"); text("미등록"); icon("고객 등록") }
        s += screen("검색") { edit(hint = "고객 검색"); button("신규 고객 추가") }
        s += screen("없음") { edit(value = phone); text("검색 결과가 없어요"); button("신규 고객 추가") }
        s += screen("신규 등록") { edit(hint = "휴대폰 번호"); edit(hint = "고객명"); button("저장") }
        s += screen("등록 완료") { text(plate); text("고객 정보"); text("010-0000-0000"); button("진행중") }
        val f = make(s)
            .rule(7, "click", "고객", 10)
            .rule(10, "click", "고객 등록", 11)
            .rule(11, "settext", "*", 12, phone)
            .rule(12, "click", "신규 고객 추가", 13)
            .rule(13, "click", "저장", 14)
        val result = run(f, tel = phone)
        assertEquals(reports.toString(), "ok", result)
        assertEquals(14, f.current)
        assertEquals(listOf(plate), saved)
        assertEquals(1, registrations)
        assertTrue(f.log.any { "입력칸(휴대폰 번호)" in it && phone in it })
        assertTrue(f.log.any { "입력칸(고객명)" in it && plate in it })
    }

    @Test fun 번호가같은고객여러명이면등록금지() {
        val f = FakeCarhos(listOf(
            screen("정비 상세") { text(plate); text("고객 정보"); text("미등록"); button("고객 등록") },
            screen("검색") { edit(hint = "고객 검색"); button("신규 고객 추가") },
            screen("여러 고객") { edit(value = phone); button("가 010-0000-0000"); button("나 010-0000-0000") }
        )).rule(0, "click", "고객 등록", 1).rule(1, "settext", "*", 2)
        assertEquals("stop", run(f, tel = phone, update = true))
        assertTrue(f.log.none { "[화면 2] click" in it })
        assertTrue(saved.isEmpty())
    }

    @Test fun 선택이_확인되지_않은_탭에서는_추가를_누르지않음() {
        val f=FakeCarhos(listOf(screen("다른 탭") {button("지금 정비");icon("+")}))
        assertEquals("stop",run(f))
        assertEquals(1,f.log.count { "click '지금 정비'" in it })
        assertTrue(f.log.none { "click '+'" in it })
    }

    @Test fun 전화로_조회한_차량의_기존_잠금_확인() {
        val f = FakeCarhos(listOf(
            screen("검색") { edit(hint = "차량번호 또는 전화번호"); button("검색") },
            screen("결과") { edit(value = phone); button("검색"); button(plate); button("등록하기") }
        )).rule(0, "settext", "*", 1)
        val guard = IntakeReservations()
        assertTrue(guard.claim(plate, Any(), f.now()))
        val intake = Intake(svc,f.pkg,"",phone,"",null,null,false,report = { reports.add(it) },
            reservations = guard).also { it.dev = f }
        assertEquals("stop", intake.execute())
        assertFalse(guard.claim(plate, Any(), f.now()))
        assertTrue(f.log.none { "[화면 1] click" in it })
        assertTrue(reports.last().contains("방금 같은 차량"))
    }

    @Test fun 전화로_찾은_번호가_목록에_있으면_새로_등록하지않음() {
        val f = FakeCarhos(listOf(
            screen("홈") {text("지금 정비");icon("+");button("차량 검색");text(plate)},
            screen("검색") { edit(hint = "차량번호 또는 전화번호"); button("검색") },
            screen("결과") { edit(value = phone);button("검색");button(plate);button("검색 닫기") }
        )).rule(0, "click", "차량 검색", 1).rule(1, "settext", "*", 2).rule(2, "click", "검색 닫기", 0)
        assertEquals("stop",run(f, p = "", tel = phone))
        assertTrue(reports.toString(),reports.last().contains("같은 차량이 보입니다"))
        assertTrue(f.log.none { "click '+'" in it })
    }

    @Test fun 전화번호로검색한차량이다수이면자동등록금지() {
        val f = FakeCarhos(listOf(
            screen("검색") { edit(hint = "차량번호 또는 전화번호"); button("검색") },
            screen("여러 차량") { edit(value = phone); button("검색"); button(plate); button("99나4567"); button("등록하기") }
        )).rule(0, "settext", "*", 1)
        assertEquals("stop", run(f, p = "", tel = phone))
        assertTrue(f.log.none { "[화면 1] click" in it })
        assertTrue(saved.isEmpty())
    }

    @Test fun 같은차_연속등록을_차단하고_이전요청의_잠금을_보존() {
        val guard = IntakeReservations()
        val f = make(flow())
        fun execute(typed: String) = Intake(svc, f.pkg, typed, "", "", null, null, false,
            report = { reports.add(it) }, reservations = guard).also { it.dev = f }.execute()
        assertEquals("ok", execute(plate))
        val total = f.log.size
        assertEquals("stop", execute("123가 4567"))
        assertEquals("stop", execute(plate))
        assertTrue(reports.last().contains("방금 같은 차량"))
        assertEquals(total, f.log.size)
        assertEquals(1, f.log.count { "click '정비 등록'" in it })
    }

    @Test fun 등록시도_시점부터_3분이며_취소는_해당요청만_가능() {
        val guard = IntakeReservations()
        val original = Any()
        val other = Any()
        assertTrue(guard.claim(plate, original, 100L))
        assertTrue(guard.markAttempt(plate, original, 5000L))
        guard.cancel(plate, other)
        assertFalse(guard.claim(plate, other, 184999L))
        assertTrue(guard.claim(plate, other, 185000L))
        guard.cancel(plate, original)
        assertFalse(guard.claim(plate, original, 185001L))
        assertFalse(guard.markAttempt(plate, original, 185001L))
    }

    @Test fun 전화번호로_찾아_등록한_차량은_직접입력으로도_재등록불가() {
        val guard = IntakeReservations()
        val f = FakeCarhos(listOf(
            screen("검색") { edit(hint = "차량번호 또는 전화번호"); button("검색") },
            screen("차량 검색") { edit(value = phone); button("검색"); button(plate) },
            screen("정비 선택") { edit(value = plate); text("검색 결과가 없어요"); button("등록하기") }
        )).rule(0, "settext", "*", 1, phone).rule(1, "settext", "*", 2, plate)
        fun execute(p: String) = Intake(svc, f.pkg, p, phone, "", null, null, false,
            report = { reports.add(it) }, reservations = guard).also { it.dev = f }.execute()
        assertEquals("stop", execute(""))
        assertEquals(1, f.log.count { "click '등록하기'" in it })
        assertEquals("stop", execute(plate))
        assertTrue(reports.last().contains("방금 같은 차량"))
        assertEquals(1, f.log.count { "click '등록하기'" in it })
    }

    @Test fun 다른앱이_카호스처럼_보여도_요청_거절() {
        val f = FakeCarhos(flow(), pkg = "test.other")
        val intake = Intake(svc, f.pkg, plate, "", "", null, null, false, report = { reports.add(it) })
        intake.dev = object : Device by f {
            override fun root(): android.view.accessibility.AccessibilityNodeInfo? =
                throw AssertionError("다른 앱의 화면을 읽으면 안 됩니다.")
        }
        assertEquals("stop", intake.execute())
        assertTrue(f.log.isEmpty())
        assertTrue(reports.last().contains("공식 카호스"))
    }

    @Test fun 구버전_입고완료버튼이그대로면중단() {
        val f = FakeCarhos(listOf(
            screen("검색") { edit(hint = "차량번호 또는 전화번호"); button("검색") },
            screen("결과") { edit(value = plate); button("검색"); text("검색 결과가 없어요"); button("등록하기") },
            screen("상세") { text(plate); button("입고완료"); button("출고완료"); button("확인") }
        )).rule(0, "settext", "*", 1).rule(1, "click", "등록하기", 2)
        assertEquals("stop", run(f))
        assertTrue(f.log.none { "click '출고완료'" in it || "click '확인'" in it })
        assertEquals(1, f.log.count { "click '입고완료'" in it })
    }
}
