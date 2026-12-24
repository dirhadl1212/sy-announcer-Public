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

    @Test fun 번호판_양옆_나사를_글자로_읽어도_번호판() {
        // 2026-12-24 실제: 399주 1781 번호판을 크게 찍었는데 앞 차(47보 0134) 정비 사진으로 들어감
        for (t in listOf("o399주1781o", "0399주17810", "e 399주 1781 e", "·399주1781·", "KIA\no399주 1781o", "|399주1781|", "399주1781-")) {
            val s = ShotText.read(t, carKnown = true, kmFilled = false)
            assertEquals(t, "399주1781", s.plate); assertNull(t, s.km)
        }
        // 두 자리 앞번호(05가)는 앞 0을 나사로 보면 안 됨
        assertEquals("05가1234", ShotText.read("05가1234", true, false).plate)
        assertEquals("05가1234", ShotText.read("o05가1234o", true, false).plate)
        // 나사 때문에 한글을 못 읽어도 다시 찍게 (정비 사진으로 안 들어감)
        assertTrue(ShotText.read("o399추1781o", true, false).plateLike)
        // 번호판 모양이 아닌 줄은 안 건드림
        assertNull(ShotText.read("o3991781o", true, false).plate)
        assertEquals("o399주1781o 부품", ShotText.unscrew("o399주1781o 부품"))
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

    // ── 규칙 (사장님 확인 2026-12-17) ──
    //  계기판: 'km' 바로 앞 숫자만, 1,000 미만 무시, km 앞 숫자가 없으면 아무것도 안 넣음
    //  안 읽는 것: 온도, 구간거리(소수점), 주행가능거리, 속도계 눈금, rpm 눈금, 시계, 기어, 연비
    @Test fun 규칙_계기판() {
        assertEquals("156564", ShotText.read("P 10 °c 156564km", false, false).km)
        // km 앞 숫자가 없을 때: 계기판 글자가 있으면 따로 떨어진 큰 숫자를 노란색(확인 필요)으로 넣음 (2026-12-19 SM5 임프레션, 아래 테스트)
        ShotText.read("평균연비 12.3\n87472\n23℃", false, false).let { assertEquals("87472", it.km); assertTrue(!it.kmSure) }
        assertNull(ShotText.read("TRIP A\n2610 km\n156564", true, false).km?.takeIf { it == "156564" })
        // 1,000 미만 무시
        assertNull(ShotText.read("주행가능거리 671 km", false, false).km)
        assertNull(ShotText.read("TRIP 55.3 km\n320 km", false, false).km)
        // 속도계 눈금 (km/h), rpm 눈금, 시계, 연비
        assertNull(ShotText.read("20\n40\n60\n80\n100\n120\n140\n160 km/h", false, false).km)
        assertNull(ShotText.read("x1000r/min\n1 2 3 4 5 6 7\n12:30\n12.3 km/L", false, false).km)
        assertEquals("156564", ShotText.read("20 40 60 80 100 120 km/h\n12:30\nP\n10 °c 156564km", false, false).km)
        // 구간거리(점 빠짐) 와 총 주행거리가 둘 다 km 옆이면 큰 쪽
        assertEquals("156564", ShotText.read("TRIP 2610 km\n156564 km", false, false).km)
        assertEquals("156564", ShotText.read("156 564 km\nTRIP 2610 km", false, false).km)
    }

    @Test fun 규칙_번호판에서는_주행거리_없음() {
        for (t in listOf("KIN 144 2951", "KIA\n14러 2951", "서울 41\n너 8965", "SORENTO\n12가 3456", "1234")) {
            assertNull(t, ShotText.read(t, false, false).km)
        }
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

    // ── 번호판인데 숫자가 붙어 읽힘 (2026-12-17 실제: 14러2951 → 'KIA) 142951- 010-5515- B2oA') ──
    //  이전에는 '번호판 없는 사진'으로 보고 플로팅 창 차(298소 2446)의 정비 사진으로 저장해 버림
    @Test fun 붙어_읽힌_번호판은_정비사진이_아님() {
        val s = ShotText.read("KIA)\n142951-\n010-5515-\nB2oA", carKnown = true, kmFilled = false)
        assertNull(s.plate); assertNull(s.km); assertNull(s.phone)
        assertEquals("14" to "2951", s.glued)
        assertTrue(s.plateLike)
        assertEquals("14" to "2951", ShotText.read("KIA) 142951-", true, false).glued)
        assertEquals("142" to "2951", ShotText.read("1422951", true, false).glued)
        // 끊긴 전화번호는 번호판 숫자가 아님
        assertNull(ShotText.read("010-5515-", true, false).plateDigits)
        assertNull(ShotText.read("0105515", true, false).glued)
    }

    @Test fun 번호판처럼_보이는_사진() {
        for (t in listOf("도 9324", "39도", "14 2951 -", "142951", "KIN 144 2951")) {
            assertTrue(t, ShotText.read(t, true, false).plateLike)
        }
        // 번호판을 다 읽었거나, 계기판·전화번호·정비 사진이면 아님
        for (t in listOf("39도 9324", "ODO 156564 km", "156564\nkm", "010-2345-6789", "BOSCH\n0 986 4B2 044", "MOBIL 1\n5W-30\n4L",
                "12345", "PART NO 123456", "엔진오일 교환")) {
            assertTrue(t, !ShotText.read(t, true, false).plateLike)
        }
    }

    @Test fun 계기판_km_줄바꿈() {
        val s = ShotText.read("156564\nkm", false, false)
        assertEquals("156564", s.km); assertNull(s.glued); assertNull(s.plate)
    }

    // ── 비추는 동안 읽은 화면들 합치기 ──
    private fun r(t: String) = ShotText.read(t, true, false)

    @Test fun 합치기_로고만_읽힌_사진은_화면들의_번호판으로() {
        val m = ShotText.merge(r("KIA"), listOf(r("KIA"), r("14러 2951"), r("KIA\n14러2951"), r("142951")))
        assertEquals("14러2951", m.plate); assertNull(m.km); assertNull(m.phone)
    }

    @Test fun 합치기_한번만_읽힌_값은_안씀() {
        val m = ShotText.merge(r("KIA"), listOf(r("14러 2951"), r("KIA")))
        assertNull(m.plate)
    }

    @Test fun 합치기_사진이_읽은_값은_안바꿈() {
        val m = ShotText.merge(r("14러 2951"), listOf(r("14라 2951"), r("14라 2951"), r("14라 2951")))
        assertEquals("14러2951", m.plate)
    }

    @Test fun 합치기_번호판_사진에_계기판_화면이_섞여도_주행거리_안넣음() {
        // 계기판을 비추다가 번호판으로 옮겨 찍음
        val frames = listOf(r("ODO 156564 km"), r("ODO 156564 km"), r("156564km"), r("14 2951"))
        val m = ShotText.merge(r("142951"), frames)
        assertNull(m.km); assertNull(m.phone)
        val m2 = ShotText.merge(r("14러 2951"), frames)
        assertNull(m2.km); assertEquals("14러2951", m2.plate)
    }

    @Test fun 합치기_계기판() {
        val m = ShotText.merge(r("TRIP A 12.3 km\nODO"), listOf(r("ODO 156564 km"), r("156564km"), r("39도 9324")))
        assertEquals("156564", m.km); assertNull(m.plate)
    }

    @Test fun 합치기_전화번호() {
        val m = ShotText.merge(r("010-2345"), listOf(r("010-2345-6789"), r("010 2345 6789")))
        assertEquals("01023456789", m.phone); assertNull(m.km); assertNull(m.plate)
    }

    @Test fun 합치기_정비사진은_그대로() {
        val m = ShotText.merge(r("엔진오일"), listOf(r("엔진오일"), r("BOSCH")))
        assertNull(m.plate); assertNull(m.km); assertNull(m.phone)
    }

    // ── 실제 사례 (2026-12-19): SM5 임프레션은 주행거리 숫자 뒤에 'km' 표시가 없어 못 읽음 ──
    //  계기판 글자(ODO·TRIP·km/h·연비·℃·속도계 눈금 …)가 함께 보일 때만, 따로 떨어진 4~7자리 숫자를 주행거리로 넣고
    //  노란색 '확인' 표시 (kmSure=false). 번호판·전화번호·부품 번호는 여전히 절대 안 됨
    @Test fun km_표시_없는_계기판() {
        val cases = mapOf(
            "ODO 123456" to "123456",
            "ODO\n123456" to "123456",
            "TRIP A 55.3\n123456" to "123456",
            "123 456\nTRIP B 1234.5" to "123456",
            "20\n40\n60\n80\n100\n120\n140\n160\nkm/h\n87472" to "87472",
            "x1000r/min\n87472\n12:30" to "87472",
            "23℃\n156564\nP R N D" to "156564",
            "평균연비 9.8 km/L\n156564" to "156564",
        )
        for ((t, want) in cases) {
            for (known in listOf(false, true)) {
                val s = ShotText.read(t, carKnown = known, kmFilled = false)
                assertEquals(t, want, s.km); assertTrue(t, !s.kmSure); assertTrue(t, !s.plateLike)
                assertEquals(t, ShotText.Kind.DASH, ShotText.kind(s))
            }
        }
        // km 옆 숫자가 있으면 그게 우선이고 확실(흰색)
        ShotText.read("ODO 87472 km\n123456", false, false).let { assertEquals("87472", it.km); assertTrue(it.kmSure) }
    }

    @Test fun km_표시_없는_계기판_안읽는것() {
        for (t in listOf(
            // 계기판 글자 없이 숫자만 → 번호판·부품 번호일 수 있어 안 넣음
            "123456", "87472", "12345", "PART NO 123456", "BOSCH\n0 986 4B2 044",
            // 구간거리 줄(점 빠짐), 주행가능거리, 시계, rpm 눈금, 연도처럼 보이는 1,000 미만
            "TRIP 2610", "주행가능거리 6710\nODO", "주행가능거리\n6710\nTRIP", "12:30\nODO", "x1000\n1 2 3 4 5 6 7", "ODO 671",
            // 소수점 있는 숫자
            "ODO 1234.5",
        )) {
            assertNull(t, ShotText.read(t, carKnown = true, kmFilled = false).km)
        }
        // 번호판(일부라도)·전화번호가 보이면 계기판 글자가 있어도 주행거리 없음
        for (t in listOf("ODO\n39도 9324", "TRIP\n도 9324", "23℃\n010-2345-6789", "km/h\n39도9324\n123456")) {
            assertNull(t, ShotText.read(t, carKnown = false, kmFilled = false).km)
        }
    }

    @Test fun 합치기_km_없는_계기판은_확인표시_유지() {
        val m = ShotText.merge(r("ODO"), listOf(r("ODO\n123456"), r("ODO 123456")))
        assertEquals("123456", m.km); assertTrue(!m.kmSure)
    }

    // ── 택배·영업용(노란) 번호판: 위에 작은 지역명 (2026-12-21 '대구 80배 5855' 를 '80배 5855' 로 읽음) ──
    @Test fun 지역명_번호판() {
        for (t in listOf(
            "대구 80\n배 5855", "대구80배5855", "대구 80배 5855",
            // 지역명이 따로 떨어져 읽히거나 줄 순서가 바뀜
            "대구\n\n80배 5855", "80배 5855\n대구", "배 5855\n대구 80", "80배5855\n대구 80", "대 구\n80 배 5855", "· 대구 ·\n80배 5855",
        )) {
            val s = ShotText.read(t, carKnown = false, kmFilled = false)
            assertEquals(t, "대구80배5855", s.plate)
            assertNull(t, s.km)
        }
        assertEquals("대구 80배 5855", Plates.pretty("대구80배5855"))
    }

    @Test fun 지역명_엉뚱하게_붙이지_않음() {
        // 자가용(지역명 없는 번호판) 옆에 '서울' 글자만 있으면 안 붙임
        assertEquals("12가3456", ShotText.read("12가 3456\n서울", false, false).plate)
        // 간판·스티커 글
        assertEquals("80배5855", ShotText.read("80배 5855\n대구광역시 택배", false, false).plate)
        // 앞 숫자가 다른 지역명 줄
        assertEquals("80배5855", ShotText.read("80배 5855\n대구 81", false, false).plate)
        // 지역명 없는 숫자 줄은 위 줄로 안 씀 (반쪽 번호판 → 다시 찍기)
        val s = ShotText.read("배 5855\n23", false, false)
        assertNull(s.plate); assertTrue(s.partialPlate)
    }

    @Test fun 전용인식기가_지역명을_더_읽음() {
        assertEquals("대구80배5855", ShotText.modelFix("80배5855", "대구80배5855", 0.7f))
        assertNull(ShotText.modelFix("80배5855", "대구80배5855", 0.5f))
        assertNull(ShotText.modelFix("80배5855", "80배5855", 0.95f))
        // 한글이 다르면 아주 확신할 때만, 지역명은 OCR 것 유지
        assertNull(ShotText.modelFix("80바5855", "80배5855", 0.8f))
        assertEquals("80배5855", ShotText.modelFix("80바5855", "80배5855", 0.95f))
        assertEquals("대구80배5855", ShotText.modelFix("대구80바5855", "80배5855", 0.95f))
        // 뒤 4자리가 다르면 안 바꿈
        assertNull(ShotText.modelFix("80배5855", "대구80배5856", 0.99f))
    }

    @Test fun 합치기_화면들이_지역명까지_읽었으면_붙임() {
        val photo = r("80배 5855")
        val m = ShotText.merge(photo, listOf(r("대구 80\n배 5855"), r("대구80배5855"), r("80배5855")))
        assertEquals("대구80배5855", m.plate)
        // 한 번만이면 안 붙임
        assertEquals("80배5855", ShotText.merge(photo, listOf(r("대구 80\n배 5855"), r("80배5855"))).plate)
    }

    // ── 실제 사례 (2026-12-21, 64무5128): 계기판 ODO 69362 km. 사진 글자 '180 - 200 TRIPA P4397 59352m ODO ECO'
    //  (km→m, 6→5 오인식), 비추는 동안 속도계 눈금 '120 140' 을 붙여 120140 이 들어감 ──
    @Test fun 속도계_눈금은_주행거리가_아님() {
        for (t in listOf("120 140", "140\n120 140\nkm/h", "100 120 km/h", "120 140 km/h\n160\n180", "ODO\n120 140", "160 180\n200\nTRIP", "20 40 60 80 100 120 km/h")) {
            assertNull(t, ShotText.read(t, carKnown = true, kmFilled = false).km)
        }
        // 화면들이 눈금을 두 번 읽어도 주행거리로 안 채움
        val m = ShotText.merge(r("180 - 200 TRIPA P4397 ODO ECO"), listOf(r("120 140\nkm/h"), r("120 140 km/h"), r("140\n120 140")))
        assertNull(m.km)
        // 진짜 세 자리씩 띄어 읽힌 주행거리는 그대로
        assertEquals("87472", ShotText.read("87 472 km", true, false).km)
        assertEquals("156564", ShotText.read("156 564 km", true, false).km)
    }

    @Test fun ODO_옆_숫자() {
        // 실제 사진 글자 그대로: 숫자는 ODO 옆이고 km 가 m 로 읽힘 → 넣되 노란색(확인)
        val s = ShotText.read("180 - 200 TRIPA P4397 59352m ODO ECO", carKnown = true, kmFilled = false)
        assertEquals("59352", s.km); assertTrue(!s.kmSure); assertTrue(!s.plateLike)
        for ((t, want) in mapOf(
            "180\n200\nTRIPA\nP4397\n69362m\nODO\nECO" to "69362",
            "TRIP A P 439.7\nODO 69362m" to "69362",
            "ODO 69362" to "69362",
            "69362 ODO" to "69362",
            "180 200\nODO 69362km" to "69362",
        )) assertEquals(t, want, ShotText.read(t, true, false).km)
        // 구간거리(P4397, 점 빠짐)는 아님
        assertNull(ShotText.read("TRIPA P4397\nODO", true, false).km)
        // 'm' 은 계기판 글자가 있을 때만 단위로 봄 (부품 사진 '5000m' 등)
        assertNull(ShotText.read("CABLE 5000m", true, false).km)
    }

    @Test fun 일곱세그먼트_숫자가_두_덩어리로_끊기고_km가_m() {
        // 2026-12-24 실제 사진(22도 0186, 빨간 계기판 126676km): 읽은 글자 'P 306 I266 75m' → 정비 사진으로 들어감
        for (t in listOf("P 306 I266 75m", "P 306\nI266 75m", "P\n306\nI266 75m", "1266 75km", "P 306 12 6676m")) {
            val s = ShotText.read(t, carKnown = true, kmFilled = false)
            assertTrue("$t → ${s.km}", s.km == "126675" || s.km == "126676"); assertTrue(t, !s.kmSure)
            assertEquals(t, ShotText.Kind.DASH, ShotText.kind(s))
        }
        // 속도계 눈금·구간거리·짧은 숫자·부품 표시는 아님
        for (t in listOf("120 140m", "TRIP A 12 345m", "CABLE 5000m", "12 34m", "주행가능거리 1 234 km 5m")) assertNull(t, ShotText.read(t, true, false).km)
        // 번호판이 보이면 주행거리 안 넣음 (기존 규칙)
        assertNull(ShotText.read("22도 0186\nI266 75m", true, false).km)
    }
}
