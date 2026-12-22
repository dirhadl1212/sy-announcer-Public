package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 카호스 흐름을 손으로 만든 가짜 화면으로 검증 (실제 화면 기록이 모이면 traces/ 기록 재생 테스트가 더 정확함).
 * 화면 글자는 Intake.kt 가 찾는 글자 그대로.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyntheticIntakeTest {
    private val svc = object : AccessibilityService() {
        override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
        override fun onInterrupt() {}
    }

    private fun intake(fake: FakeCarhos, plate: String, phone: String, km: String, says: MutableList<String>, dumps: MutableList<String> = ArrayList()) =
        Intake(svc, fake.pkg, plate, phone, km, "x.Main", null, false, report = { says.add(it) }, dump = { r, j -> dumps.add("$r:$j") })
            .also { it.dev = fake }

    // 신규 차량 + 신규 고객: 이름 칸에 카호스가 미리 넣어 둔 전화번호를 차 이름으로 덮어써야 함
    private fun newCarScreens() = listOf(
        /*0*/ screen("첫 화면") { text("진행상태"); text("의뢰일 기준"); button("차량번호 검색") },
        /*1*/ screen("검색") { edit(hint = "차량번호 또는 전화번호"); button("검색") },
        /*2*/ screen("검색 결과 없음") { edit(value = "12가3456"); button("검색"); button("등록하기"); text("검색 결과가 없어요") },
        /*3*/ screen("새 정비") { button("입고완료"); text("12가3456"); text("기아 쏘렌토 (MQ4)"); text("차량 정보"); text("고객 정보"); text("미등록"); button("고객 등록"); button("주행거리 입력") },
        /*4*/ screen("고객 목록") { edit(hint = "고객 검색"); button("신규 고객 추가") },
        /*5*/ screen("고객 목록 검색") { edit(value = "01012345678"); text("\"01012345678\" 검색 결과가 없어요"); button("신규 고객 추가") },
        /*6*/ screen("신규 고객") { text("거래처명"); text("이름"); edit(value = "01012345678"); text("전화번호"); edit(hint = "전화번호 입력"); button("등록") },
        /*7*/ screen("새 정비(고객 연결됨)") { button("입고완료"); text("12가3456"); text("기아 쏘렌토 (MQ4)"); text("차량 정보"); text("고객 정보"); text("전화번호"); text("010-1234-5678"); button("주행거리 입력") },
        /*8*/ screen("주행거리") { edit(hint = "주행거리"); button("저장") },
        /*9*/ screen("입고 확인") { text("입고완료 하시겠어요?"); button("입고완료하기") },
        /*10*/ screen("첫 화면(끝)") { text("진행상태"); text("의뢰일 기준"); button("차량번호 검색") },
    )

    @Test fun 신규차량_신규고객_등록() {
        val fake = FakeCarhos(newCarScreens())
            .rule(0, "click", "차량번호 검색", 1)
            .rule(1, "settext", "입력칸(차량번호 또는 전화번호)", 2, "12가3456")
            .rule(2, "click", "등록하기", 3)
            .rule(3, "click", "고객 등록", 4)
            .rule(4, "settext", "입력칸(고객 검색)", 5)
            .rule(5, "click", "신규 고객 추가", 6)
            .rule(6, "click", "등록", 7)
            .rule(7, "click", "주행거리 입력", 8)
            .rule(8, "click", "저장", 7)
            .rule(7, "click", "입고완료", 9)
            .rule(9, "click", "입고완료하기", 10)
        val says = ArrayList<String>(); val dumps = ArrayList<String>()
        val result = intake(fake, "12가3456", "01012345678", "54321", says, dumps).execute()
        assertEquals("멈춤 — 기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n"), "ok", result)
        assertTrue(fake.log.joinToString("\n"), fake.log.any { it.contains("← '쏘렌토3456'") })
        assertTrue(fake.log.joinToString("\n"), fake.log.any { it.contains("← '54321'") })
        assertEquals(10, fake.current)
        // 잘 끝나도 기록은 넘김 (저장은 '화면 기록 모드'일 때만 — ReaderService가 거름)
        assertEquals(1, dumps.size)
        assertTrue(dumps[0].startsWith("ok:"))
        // 그 기록을 그대로 재생해도 똑같이 끝나야 함 (traces/ 재생 테스트가 이렇게 돎)
        val again = FakeCarhos.fromTrace(org.json.JSONObject(dumps[0].substringAfter(':')))
        val r2 = intake(again, "12가3456", "01012345678", "54321", ArrayList()).execute()
        assertEquals("재생 기록:\n" + again.log.joinToString("\n"), "ok", r2)
    }

    // 실제 카호스 (2026-12-18 사장님 화면): 전화번호로 검색해 없으면 '신규 고객 추가'는 없고 '+ "010…" 신규 등록' 줄만 보임
    @Test fun 신규고객_검색결과없음_신규등록_줄을_누름() {
        val screens = newCarScreens().toMutableList()
        screens[5] = screen("고객 목록 검색") { edit(value = "01012345678"); text("전체 고객 872명"); button("\"01012345678\" 신규 등록") }
        val fake = FakeCarhos(screens)
            .rule(0, "click", "차량번호 검색", 1)
            .rule(1, "settext", "입력칸(차량번호 또는 전화번호)", 2, "12가3456")
            .rule(2, "click", "등록하기", 3)
            .rule(3, "click", "고객 등록", 4)
            .rule(4, "settext", "입력칸(고객 검색)", 5)
            .rule(5, "click", "\"01012345678\" 신규 등록", 6)
            .rule(6, "click", "등록", 7)
            .rule(7, "click", "주행거리 입력", 8)
            .rule(8, "click", "저장", 7)
            .rule(7, "click", "입고완료", 9)
            .rule(9, "click", "입고완료하기", 10)
        val says = ArrayList<String>()
        val result = intake(fake, "12가3456", "01012345678", "54321", says).execute()
        assertEquals("멈춤 — 기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n"), "ok", result)
        assertTrue(fake.log.joinToString("\n"), fake.log.any { it.contains("← '쏘렌토3456'") })
        assertTrue(fake.log.joinToString("\n"), fake.log.any { it.contains("← '01012345678'") })
        assertEquals(10, fake.current)
    }

    // 실제 사례 (2026-12-19 스파크 06다0765): 입고 뒤 전화번호 사진 → '정보 추가'. 고객 미등록이라 전화번호로 찾고, 없어서 뒤4자리로도 찾고,
    // '"0765" 신규 등록' → 이름 칸에 '0765'가 미리 들어간 새 고객 화면. 이름=스파크0765, 전화번호 넣고 등록까지 끝나야 함
    @Test fun 정보추가_미등록고객_뒤4자리검색후_신규등록() {
        val screens = listOf(
            /*0*/ screen("그 차 화면") { button("입고완료"); text("06다0765"); text("쉐보레 스파크"); text("차량 정보"); text("고객 정보"); text("미등록"); button("고객 등록") },
            /*1*/ screen("고객 목록") { edit(hint = "고객 검색"); button("신규 고객 추가"); text("이름 / 거래처명") },
            /*2*/ screen("전화번호 검색") { edit(value = "01056886672"); text("전체 고객 872명"); button("\"01056886672\" 신규 등록"); text("이름 / 거래처명") },
            /*3*/ screen("뒤4자리 검색") { edit(value = "0765"); text("전체 고객 872명"); button("\"0765\" 신규 등록"); text("이름 / 거래처명") },
            /*4*/ screen("새 고객") { text("이름 / 거래처명"); edit(value = "0765"); text("전화번호"); edit(hint = "전화번호 입력"); text("이메일"); edit(hint = "이메일 주소 입력"); button("등록") },
            /*5*/ screen("그 차 화면(고객 연결됨)") { button("입고완료"); text("06다0765"); text("쉐보레 스파크"); text("차량 정보"); text("고객 정보"); text("전화번호"); text("010-5688-6672") },
        )
        val fake = FakeCarhos(screens)
            .rule(0, "click", "고객 등록", 1)
            .rule(1, "settext", "*", 2, "01056886672")
            .rule(2, "settext", "*", 3, "0765")
            .rule(3, "click", "\"0765\" 신규 등록", 4)
            .rule(4, "click", "등록", 5)
        val says = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "06다0765", "01056886672", "", "x.Main", null, true, report = { says.add(it) }, dump = { _, _ -> })
            .also { it.dev = fake }.execute()
        val log = "기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n")
        assertEquals(log, "ok", r)
        assertTrue(log, fake.log.any { it.contains("← '스파크0765'") })
        assertTrue(log, fake.log.any { it.contains("← '01056886672'") && it.contains("화면 4") })
        assertEquals(log, 5, fake.current)
    }

    @Test fun 멈추면_화면_기록을_남김() {
        // '등록하기'를 눌러도 새 정비 화면이 안 열리는 카호스 → 멈춤 + 기록
        val fake = FakeCarhos(newCarScreens())
            .rule(0, "click", "차량번호 검색", 1)
            .rule(1, "settext", "입력칸(차량번호 또는 전화번호)", 2)
        val says = ArrayList<String>(); val dumps = ArrayList<String>()
        val result = intake(fake, "12가3456", "01012345678", "", says, dumps).execute()
        assertEquals("stop", result)
        assertEquals(1, dumps.size)
        val j = org.json.JSONObject(dumps[0].substringAfter(':'))
        assertEquals("stop", j.getString("result"))
        assertTrue(j.getString("message").contains("새 정비 화면이 안 열림"))
        assertTrue(j.getJSONArray("screens").length() >= 2)
        // 기록 그대로 다시 재생하면 똑같이 멈춰야 함 (기록 재생 테스트가 제대로 도는지 확인)
        val again = FakeCarhos.fromTrace(j)
        val r2 = intake(again, "12가3456", "01012345678", "", ArrayList()).execute()
        assertEquals("stop", r2)
    }

    // 주행거리: 재방문 차는 '주행거리 입력' 버튼 대신 예전 숫자가 보이고, 입력칸에도 예전 숫자가 들어 있음
    private fun mileageScreens(link: ScreenBuilder.() -> Unit, popupSave: String) = listOf(
        /*0*/ screen("그 차 화면") { button("입고완료"); text("12가3456"); text("차량 정보"); link(); text("고객 정보"); text("전화번호"); text("010-1234-5678") },
        /*1*/ screen("주행거리 창") { text("주행거리"); edit(value = "45000"); button(popupSave) },
    )

    private fun runMileage(fake: FakeCarhos): Pair<String, String> {
        val says = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "12가3456", "", "54321", "x.Main", null, true, report = { says.add(it) }, dump = { _, _ -> })
            .also { it.dev = fake }.execute()
        return r to ("기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n"))
    }

    @Test fun 주행거리_재방문차_예전숫자_옆을_누름() {
        val fake = FakeCarhos(mileageScreens({ text("주행거리"); button("45,000km") }, "확인"))
            .rule(0, "click", "45,000km", 1)
            .rule(1, "click", "확인", 0)
        val (r, log) = runMileage(fake)
        assertEquals(log, "ok", r)
        assertTrue(log, fake.log.any { it.contains("← '54321'") })
        assertEquals(0, fake.current)
    }

    @Test fun 주행거리_한칸에_글자와_숫자() {
        val fake = FakeCarhos(mileageScreens({ button("주행거리 45,000 km") }, "저장"))
            .rule(0, "click", "주행거리 45,000 km", 1)
            .rule(1, "click", "저장", 0)
        val (r, log) = runMileage(fake)
        assertEquals(log, "ok", r)
        assertTrue(log, fake.log.any { it.contains("← '54321'") })
    }

    @Test fun 주행거리가능거리는_누르지_않음() {
        val fake = FakeCarhos(mileageScreens({ text("주행가능거리 500km"); button("주행거리 입력") }, "저장"))
            .rule(0, "click", "주행거리 입력", 1)
            .rule(1, "click", "저장", 0)
        val (r, log) = runMileage(fake)
        assertEquals(log, "ok", r)
        assertTrue(log, fake.log.none { it.contains("'주행가능거리") })
    }

    @Test fun 주행거리_칸이_없으면_끝알림에_알려줌() {
        val fake = FakeCarhos(mileageScreens({ text("메모") }, "저장"))
        val says = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "12가3456", "", "54321", "x.Main", null, true, report = { says.add(it) }, dump = { _, _ -> })
            .also { it.dev = fake }.execute()
        assertEquals("ok", r)
        assertTrue(says.joinToString("\n"), says.last().contains("주행거리 54,321km 는 못 넣었습니다"))
    }

    // 2026-12-22 사장님: 전화번호를 안 찍고 입고 → 연락처에 '차 이름+뒤4자리' 연락처가 있는데 카호스에 번호가 안 들어감.
    // 이제 전화번호가 없으면 연락처에서 찾아(차 화면 글로 만든 이름이 맞을 때만) 그 번호로 고객 등록
    @Test fun 전화번호_안찍음_연락처에서_찾아_고객등록() {
        val fake = FakeCarhos(newCarScreens())
            .rule(0, "click", "차량번호 검색", 1)
            .rule(1, "settext", "입력칸(차량번호 또는 전화번호)", 2, "12가3456")
            .rule(2, "click", "등록하기", 3)
            .rule(3, "click", "고객 등록", 4)
            .rule(4, "settext", "입력칸(고객 검색)", 5)
            .rule(5, "click", "신규 고객 추가", 6)
            .rule(6, "click", "등록", 7)
            .rule(7, "click", "입고완료", 9)
            .rule(9, "click", "입고완료하기", 10)
        val says = ArrayList<String>(); val asked = ArrayList<String>(); val dumps = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "12가3456", "", "", "x.Main", null, false, report = { says.add(it) }, dump = { a, j -> dumps.add("$a:$j") },
            contacts = { p, snip -> CarName.contactName(snip, p).also { asked.add(it.orEmpty()) }.let { if (it == "쏘렌토3456") "01012345678" else "" } })
            .also { it.dev = fake }.execute()
        val log = "기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n")
        assertEquals(log, "ok", r)
        assertEquals(log, listOf("쏘렌토3456"), asked)
        assertTrue(log, fake.log.any { it.contains("← '쏘렌토3456'") })
        assertTrue(log, fake.log.any { it.contains("← '01012345678'") })
        assertTrue(log, says.any { it.contains("연락처에서 찾은 번호 010-1234-5678") })
        assertEquals(10, fake.current)
        // 기록을 재생해도 같은 번호로 똑같이 끝나야 함
        val j = org.json.JSONObject(dumps[0].substringAfter(':'))
        assertEquals("01012345678", j.getJSONObject("input").getString("contactPhone"))
    }

    @Test fun 전화번호_안찍음_연락처에도_없으면_고객등록_건너뜀() {
        val fake = FakeCarhos(newCarScreens())
            .rule(0, "click", "차량번호 검색", 1)
            .rule(1, "settext", "입력칸(차량번호 또는 전화번호)", 2, "12가3456")
            .rule(2, "click", "등록하기", 3)
            .rule(3, "click", "입고완료", 9)
            .rule(9, "click", "입고완료하기", 10)
        val says = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "12가3456", "", "", "x.Main", null, false, report = { says.add(it) }, contacts = { _, _ -> "" })
            .also { it.dev = fake }.execute()
        val log = "기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n")
        assertEquals(log, "ok", r)
        assertTrue(log, fake.log.none { it.contains("고객 등록") && it.contains("click") })
        assertTrue(log, says.any { it.contains("연락처에도 없어 고객 등록은 건너뜀") })
    }

    // '정보 수정'(이미 열린 차)도 전화번호 없이 누르면 연락처에서 찾아 넣음
    @Test fun 정보수정_전화번호없이_연락처에서_찾아_넣음() {
        val screens = listOf(
            /*0*/ screen("그 차 화면") { button("입고완료"); text("06다0765"); text("쉐보레 스파크"); text("차량 정보"); text("고객 정보"); text("미등록"); button("고객 등록") },
            /*1*/ screen("고객 목록") { edit(hint = "고객 검색"); button("신규 고객 추가"); text("이름 / 거래처명") },
            /*2*/ screen("전화번호 검색") { edit(value = "01056886672"); text("전체 고객 872명"); button("\"01056886672\" 신규 등록"); text("이름 / 거래처명") },
            /*3*/ screen("뒤4자리 검색") { edit(value = "0765"); text("전체 고객 872명"); button("\"0765\" 신규 등록"); text("이름 / 거래처명") },
            /*4*/ screen("새 고객") { text("이름 / 거래처명"); edit(value = "0765"); text("전화번호"); edit(hint = "전화번호 입력"); text("이메일"); edit(hint = "이메일 주소 입력"); button("등록") },
            /*5*/ screen("그 차 화면(고객 연결됨)") { button("입고완료"); text("06다0765"); text("쉐보레 스파크"); text("차량 정보"); text("고객 정보"); text("전화번호"); text("010-5688-6672") },
        )
        val fake = FakeCarhos(screens)
            .rule(0, "click", "고객 등록", 1)
            .rule(1, "settext", "*", 2, "01056886672")
            .rule(2, "settext", "*", 3, "0765")
            .rule(3, "click", "\"0765\" 신규 등록", 4)
            .rule(4, "click", "등록", 5)
        val says = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "06다0765", "", "", "x.Main", null, true, report = { says.add(it) }, dump = { _, _ -> },
            contacts = { p, snip -> if (CarName.contactName(snip, p) == "스파크0765") "010-5688-6672" else "" })
            .also { it.dev = fake }.execute()
        val log = "기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n")
        assertEquals(log, "ok", r)
        assertTrue(log, fake.log.any { it.contains("← '스파크0765'") })
        assertTrue(log, fake.log.any { it.contains("← '01056886672'") && it.contains("화면 4") })
        assertEquals(log, 5, fake.current)
    }

    // 2026-12-22 사장님: 입고가 끝나면 그 고객을 휴대폰 연락처에도 (이름 '차 이름 뒤4자리' + 전화번호). 저장 여부 판단은 도우미(ContactSaver)
    @Test fun 입고끝나면_연락처저장_요청() {
        val fake = FakeCarhos(newCarScreens())
            .rule(0, "click", "차량번호 검색", 1)
            .rule(1, "settext", "입력칸(차량번호 또는 전화번호)", 2, "12가3456")
            .rule(2, "click", "등록하기", 3)
            .rule(3, "click", "고객 등록", 4)
            .rule(4, "settext", "입력칸(고객 검색)", 5)
            .rule(5, "click", "신규 고객 추가", 6)
            .rule(6, "click", "등록", 7)
            .rule(7, "click", "입고완료", 9)
            .rule(9, "click", "입고완료하기", 10)
        val says = ArrayList<String>(); val saved = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "12가3456", "01012345678", "", "x.Main", null, false, report = { says.add(it) },
            finished = { p, ph, snip -> saved.add("$p/$ph/${CarName.contactName(snip, p)}") })
            .also { it.dev = fake }.execute()
        val log = "기록:\n" + fake.log.joinToString("\n") + "\n" + says.joinToString("\n")
        assertEquals(log, "ok", r)
        assertEquals(log, listOf("12가3456/01012345678/쏘렌토3456"), saved)
    }

    @Test fun 입고가_멈추면_연락처저장_안함() {
        val fake = FakeCarhos(newCarScreens())
            .rule(0, "click", "차량번호 검색", 1)
            .rule(1, "settext", "입력칸(차량번호 또는 전화번호)", 2)
        val saved = ArrayList<String>()
        val r = Intake(svc, fake.pkg, "12가3456", "01012345678", "", "x.Main", null, false, report = { },
            finished = { p, ph, _ -> saved.add("$p/$ph") })
            .also { it.dev = fake }.execute()
        assertEquals("stop", r)
        assertEquals(0, saved.size)
    }
}
