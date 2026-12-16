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
}
