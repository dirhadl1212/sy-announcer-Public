package kr.sy.announcer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 카메라 글자 나누기 회귀 테스트. 여기서 실패하면 기기 업데이트가 안 나감.
 * 사진 글자는 ML Kit가 실제로 읽는 모양(줄바꿈·띄어쓰기·오인식) 그대로 적음.
 */
class ShotTextTest {

    // ── 번호판 사진: 어떤 경우에도 주행거리 칸에 숫자가 들어가면 안 됨 ──
    private val plateShots = listOf(
        "39도9324", "39도 9324", "39 도 9324", "39도\n9324", "서울 39도 9324",
        "123가4567", "12가 3456\nHYUNDAI",
        // 한글을 잘못 읽은 번호판 (반쪽·숫자만)
        "39 9324", "399324", "39E9324", "39도", "도 9324", "9324",
        "KIA\n39 9324", "SORENTO\n12 3456", "ECO\n39 9324", "HYBRID\n399324",
    )

    @Test fun 번호판_사진은_주행거리가_안됨_차를_모를때() {
        for (t in plateShots) {
            val s = ShotText.read(t, carKnown = false, kmFilled = false)
            assertNull("'$t' 를 주행거리로 읽음: ${s.km}", s.km)
        }
    }

    @Test fun 번호판_사진은_주행거리가_안됨_차를_알때() {
        for (t in plateShots) assertNull(t, ShotText.read(t, carKnown = true, kmFilled = false).km)
    }

    @Test fun 번호판_읽기() {
        assertEquals("39도9324", ShotText.read("39도 9324", false, false).plate)
        assertEquals("39도9324", ShotText.read("KIA\n39도 9324", true, true).plate)
        assertEquals("12가3456", ShotText.read("12가 3456\nHYUNDAI", false, false).plate)
    }

    @Test fun 반쪽_번호판은_다시_찍기() {
        assertTrue(ShotText.read("도 9324", false, false).partialPlate)
        assertTrue(ShotText.read("39도", false, false).partialPlate)
    }

    // ── 계기판 사진 ──
    @Test fun 계기판_km_옆_숫자() {
        assertEquals("87472", ShotText.read("ODO 87472 km\nTRIP A 55.3 km", false, false).km)
        assertEquals("87472", ShotText.read("87 472 km", true, false).km)
        assertEquals("125310", ShotText.read("125,310 km", false, false).km)
    }

    @Test fun 주행가능거리는_뺌() {
        assertEquals("87472", ShotText.read("주행가능거리 671 km\nODO 87472 km", false, false).km)
    }

    @Test fun km_글자가_안읽힌_계기판_차를_모를때() {
        // km 가 안 읽혔어도 계기판 글자(연비·TRIP·℃)가 있으면 주행거리로 (계기판 먼저 찍기)
        assertEquals("87472", ShotText.read("평균연비 12.3\n87472\n23℃", false, false).km)
        assertEquals("87472", ShotText.read("TRIP 55.3\n87472", false, false).km)
    }

    @Test fun km_글자가_안읽힌_계기판_차를_알때는_안읽음() {
        // 차를 알면 정비 사진일 수 있으니 예전처럼 확실할 때만
        assertNull(ShotText.read("평균연비 12.3\n87472\n23℃", true, false).km)
    }

    @Test fun 숫자_못읽은_계기판은_계기판으로_표시() {
        val s = ShotText.read("ODO km\nTRIP", false, false)
        assertNull(s.km); assertTrue(s.dashboard)
    }

    // ── 전화번호 ──
    @Test fun 전화번호() {
        val s = ShotText.read("010-2345-6789", false, false)
        assertEquals("01023456789", s.phone); assertNull(s.km); assertNull(s.plate)
    }

    // ── 정비 사진(부품 번호 등)은 아무것도 아님 ──
    @Test fun 정비_사진() {
        for (t in listOf("BOSCH\n0 986 4B2 044", "MOBIL 1\n5W-30\n4L", "12345")) {
            val s = ShotText.read(t, carKnown = true, kmFilled = false)
            assertNull(t, s.km); assertNull(t, s.plate); assertNull(t, s.phone)
        }
    }

    // ── 찍는 순서: 번호판→계기판→전화, 계기판→번호판→전화, 전화→계기판→번호판 모두 같은 결과 ──
    private fun fill(order: List<String>, floating: Boolean): Triple<String?, String?, String?> {
        var plate: String? = null; var phone: String? = null; var km: String? = null
        for (t in order) {
            val s = ShotText.read(t, carKnown = floating || plate != null, kmFilled = km != null)
            s.plate?.let { plate = it }; s.phone?.let { phone = it }; s.km?.let { km = it }
        }
        return Triple(plate, phone, km)
    }

    @Test fun 찍는_순서_상관없음() {
        val plate = "39도 9324"; val dash = "ODO 87472 km\n23℃"; val tel = "010-2345-6789"
        val want = Triple("39도9324", "01023456789", "87472")
        for (floating in listOf(false, true)) {
            assertEquals(want, fill(listOf(plate, dash, tel), floating))
            assertEquals(want, fill(listOf(dash, plate, tel), floating))
            assertEquals(want, fill(listOf(tel, dash, plate), floating))
            assertEquals(want, fill(listOf(dash, tel, plate), floating))
        }
    }

    @Test fun 계기판_km_안읽혀도_먼저_찍으면_읽힘() {
        val dash = "평균연비 12.3\n87472\nTRIP"
        assertEquals("87472", fill(listOf(dash, "39도 9324"), floating = false).third)
        // 번호판 먼저, 그다음 반쪽만 읽힌 번호판을 또 찍어도 주행거리 안 생김
        assertNull(fill(listOf("39도 9324", "39 9324"), floating = false).third)
        assertNull(fill(listOf("39 9324", "399324"), floating = false).third)
    }

    // ── 실제 사례 (2026-12-17): 실제 156564 인데 2610 이 들어감 ──
    @Test fun 구간거리_점이_빠져도_총주행거리를_고름() {
        // TRIP 261.0 km 의 점이 안 읽혀 '2610 km' 가 되고, 총 주행거리 156564 옆 km 는 안 읽힌 경우
        assertEquals("156564", ShotText.read("TRIP A\n2610 km\n156564", false, false).km)
        assertEquals("156564", ShotText.read("2610 km\nODO 156564", true, false).km)
        assertEquals("156564", ShotText.read("TRIP 2610 km\n156564 km", false, false).km)
        assertEquals("156564", ShotText.read("156 564 km\nTRIP 2610 km", false, false).km)
    }

    @Test fun 확실하지_않은_주행거리는_표시() {
        assertTrue(ShotText.read("ODO 156564 km", false, false).kmSure)
        assertEquals(false, ShotText.read("TRIP A\n2610 km\n156564", false, false).kmSure)
    }

    @Test fun 상자_글씨를_숫자로_바꾸지_않음() {
        // 'ZGIO' 같은 영어 글자를 계기판 글꼴 보정으로 2610 으로 만들면 안 됨
        for (t in listOf("ZGIO\nKMS", "BOSS ZGIO km", "SKMA ZGIO", "TOTAL ZOIG\nODO")) {
            assertNull(t, ShotText.read(t, carKnown = false, kmFilled = false).km)
        }
    }

    // ── 실제 사례 (2026-12-17): 번호판 '14 2951 -' 로 한글이 빠짐 ──
    @Test fun 한글_빠진_번호판_숫자() {
        val s = ShotText.read("14 2951 -", carKnown = false, kmFilled = true)
        assertEquals("14" to "2951", s.plateDigits); assertNull(s.km); assertNull(s.plate)
        assertEquals("142" to "2951", ShotText.read("142 2951", false, false).plateDigits)
        assertEquals("14" to "2951", ShotText.read("KIA\n14·2951", false, false).plateDigits)
        // 한글이 읽히면 번호판 그대로
        assertNull(ShotText.read("14무 2951", false, false).plateDigits)
        assertEquals("14무2951", ShotText.read("14무 2951", false, false).plate)
    }

    @Test fun 한글_빠진_번호판으로_착각하지_않음() {
        for (t in listOf("ODO 156564 km", "10 °c 156564km", "142951", "BOSCH\n0 986 4B2 044", "010 2345 6789", "TRIP 12 3456 km", "MOBIL 1\n5W-30\n4L")) {
            assertNull(t, ShotText.read(t, false, false).plateDigits)
        }
    }

    @Test fun 실제_계기판_글자() {
        assertEquals("156564", ShotText.read("문 열림\nP\n10 °c 156564km\n120\n100\nkm/h\n80\n60\n40\n20", false, false).km)
    }

    // ── 번호판 전용 인식기 결과 거르기 ──
    @Test fun 전용인식기_결과_받기() {
        assertEquals("14무2951", ShotText.acceptModel("14무2951", "14 2951 -"))
        assertEquals("서울41너8965", ShotText.acceptModel("서울41너8965", "서울41\n8965"))
        // 뒤 4자리가 OCR 글자에 없으면 버림 (엉뚱한 곳을 읽은 것)
        assertNull(ShotText.acceptModel("14무2951", "14 2961"))
        // 번호판 모양이 아니면 버림
        assertNull(ShotText.acceptModel("4무2951", "4 2951"))
        assertNull(ShotText.acceptModel("142951", "14 2951"))
    }

    @Test fun 전용인식기_CTC_풀기() {
        val labels = listOf("", "1", "4", "무", "2", "9", "5")
        fun row(k: Int) = FloatArray(labels.size) { if (it == k) 0f else -9f }
        // 1 1 _ 4 무 _ 2 9 5 5 _ 1  → '14무2951'
        val p = arrayOf(row(1), row(1), row(0), row(2), row(3), row(0), row(4), row(5), row(6), row(6), row(0), row(1))
        assertEquals("14무2951", PlateModel.decode(p, labels).first)
    }

    // ── 실제 사례 (2026-12-17): '러'를 못 읽음 + KIA 로고를 'KIN'으로 읽음 ──
    @Test fun 러를_다른_글자로_읽은_번호판() {
        for (t in listOf("14리2951", "14 리 2951", "KIN\n14리 2951", "14Ef 2951", "KIN\n14 2951")) {
            val s = ShotText.read(t, carKnown = false, kmFilled = false)
            assertEquals(t, "14" to "2951", s.plateDigits); assertNull(t, s.km)
        }
        // '러'를 제대로 읽으면 그대로 번호판
        assertEquals("14러2951", ShotText.read("KIN\n14러 2951", false, false).plate)
        assertEquals("14러2951", ShotText.acceptModel("14러2951", "KIN\n14리 2951"))
    }

    // 실제 화면: '읽은 글자: KIN 144 2951' ('러'를 숫자 4로, KIA 로고를 KIN으로 읽음)
    @Test fun 러를_숫자4로_읽고_로고가_붙은_번호판() {
        val s = ShotText.read("KIN 144 2951", carKnown = false, kmFilled = true)
        assertEquals("144" to "2951", s.plateDigits); assertNull(s.km); assertNull(s.plate)
        // 전용 인식기가 '14러2951'로 읽으면 받음 (뒤 4자리 같음)
        assertEquals("14러2951", ShotText.acceptModel("14러2951", "KIN 144 2951"))
        assertNull(ShotText.read("KIN 144 2951", false, false).km)
    }

    // ── 실제 사례 (2026-12-17): 계기판 '10°C 156564km' 의 온도 10 을 주행거리에 붙여 읽음 ──
    @Test fun 온도는_주행거리가_아님() {
        for (t in listOf("10 °c 156564km", "10°C 156564 km", "10 c 156564km", "10℃ 156564km", "-5℃ 156564km",
                "10 156564km", "P 10 °c 156564km", "10°c\n156564km", "문 열림\nP\n10 °c 156564km")) {
            assertEquals(t, "156564", ShotText.read(t, carKnown = false, kmFilled = false).km)
            assertEquals(t, "156564", ShotText.read(t, carKnown = true, kmFilled = false).km)
        }
    }

    @Test fun km_앞_띄어읽힌_숫자는_세자리씩만_붙임() {
        assertEquals("87472", ShotText.read("87 472 km", false, false).km)
        assertEquals("156564", ShotText.read("156 564 km", false, false).km)
        assertEquals("156564", ShotText.read("156,564km", false, false).km)
    }
}
