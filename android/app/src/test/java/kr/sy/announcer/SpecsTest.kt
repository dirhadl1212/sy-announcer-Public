package kr.sy.announcer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 차량 제원 뽑기 테스트. 카호스 차량 상세 화면 글(접근성으로 읽히는 모양)을 그대로 넣어 확인.
 */
class SpecsTest {

    // 스크린샷의 그랜저 HG 상세 화면 (잠긴 제원 칸 라벨도 화면엔 보이지만 값은 없음)
    private val grandeurScreen = """
        43루3777 고객 차량 정보 정비 이력 메모 이력 모든 작업
        차량 정보 리콜 0건
        모델명 현대 그랜저 HG 3.0 가솔린 2WD 2013
        원부 차명 그랜저(GRANDEUR)
        차대번호 KMHFF41EBEA308425
        제조일자 2013.07.13
        등록연월일 엔진 엔진오일 미션 미션오일 구동방식 색상
        차량 제원·호환 부품 구독하면 사용할 수 있어요 요금제 보기
    """.trimIndent()

    @Test fun grandeurHgFullSpec() {
        val s = Specs.from(grandeurScreen)
        assertNotNull(s)
        s!!
        assertTrue(s.engine!!.contains("G6DG"))
        assertTrue(s.engineOil!!.contains("5W-30"))
        assertEquals("6단 자동변속기", s.mission)
        assertEquals("현대 순정 ATF SP-IV", s.missionOil)
        assertEquals("전륜(2WD)", s.drive)
        assertEquals("가솔린", s.fuel)
        assertEquals("3.0", s.displacement)
        assertEquals("2014년식", s.year) // 차대번호 10번째 자리 E = 2014
        // 표시 항목이 비어 있지 않아야 함
        assertTrue(s.rows().isNotEmpty())
    }

    @Test fun unknownModelStillShowsBasics() {
        val screen = "모델명 기아 K5 2.0 가솔린 2018 차대번호 KNAGM4AD5J5000000"
        val s = Specs.from(screen)
        assertNotNull(s)
        s!!
        assertEquals("기아", s.maker)
        assertEquals("가솔린", s.fuel)
        assertEquals("2.0", s.displacement)
        assertEquals("2018년식", s.year)
        assertNull(s.engine) // 아직 제원표에 없는 차종 → 엔진은 비움(틀린 값 금지)
    }

    @Test fun nonVehicleScreenReturnsNull() {
        // 고객 목록처럼 차량 상세가 아닌 화면은 제원 칸을 숨김
        assertNull(Specs.from("고객 목록 홍길동 010-1234-5678 김철수 010-9876-5432"))
    }

    @Test fun vinYearDecoded() {
        val s = Specs.from("차대번호 KMHE341FBHA123456 가솔린")
        assertNotNull(s)
        assertEquals("2017년식", s!!.year) // 10번째 자리 H = 2017
    }

    // 휴대폰·태블릿 카호스 '앱' 차량정보 탭: 연료·배기량·차대번호는 잠금칸 뒤로 숨어
    // 화면엔 '원부 차명'과 '제조일자'만 남음 → 그것만으로 세대·엔진오일 추정
    private val appScreen = """
        47누 5049 고객 차량 정보 정비 결제내역
        원부 차명 그랜저(GRANDEUR)
        제조일자 2015.04.27
        등록연월일 엔진 엔진오일 미션 미션오일 구동방식 색상
        차량 제원 호환 부품 구독하면 사용할 수 있어요 요금제 보기
    """.trimIndent()

    @Test fun appScreenGrandeurByManufactureDate() {
        val s = Specs.from(appScreen)
        assertNotNull(s)
        s!!
        assertEquals("그랜저 HG", s.model)          // 2015 제조 → HG 세대로 추정
        assertTrue(s.engineOil!!.contains("5W-30")) // HG 엔진오일
        assertTrue(s.year!!.contains("2015"))
        assertTrue(s.rows().isNotEmpty())
    }

    @Test fun grandeurGenerationByYear() {
        assertEquals("그랜저 IG", Specs.from("원부 차명 그랜저 제조일자 2019.08.01 엔진오일 구독하면")!!.model)
        assertEquals("그랜저 GN7", Specs.from("원부 차명 그랜저 제조일자 2023.02.10 엔진오일 구독하면")!!.model)
    }

    @Test fun importBrandByName() {
        val bmw = Specs.from("원부 차명 BMW 520d 제조일자 2018.05.10 엔진오일 구독하면")
        assertNotNull(bmw)
        assertTrue(bmw!!.engineOil!!.contains("LL-04"))
        val benz = Specs.from("원부 차명 벤츠 E220 제조일자 2019.01.01 엔진오일 구독하면")
        assertTrue(benz!!.engineOil!!.contains("MB 229"))
    }
}
