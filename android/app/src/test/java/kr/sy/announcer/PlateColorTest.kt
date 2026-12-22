package kr.sy.announcer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 노란 번호판 범위 찾기 (2026-12-21 택배차 '대구 80배 5855' — 글자 줄 칸이 왼쪽 작은 지역명을 빼먹던 문제) */
class PlateColorTest {
    private val YELLOW = 0xE8C21A; private val INK = 0x151515; private val WHITE = 0xEDEDED; private val BOLT = 0x8A8A8A

    /** 흰 범퍼 위 노란 판 (x 50..329, y 40..99). 글자는 세로 막대, 왼쪽(60..85)에 작은 지역명 두 줄, 나사 둘 */
    private fun scene(w: Int = 400, h: Int = 160, plateColor: Int = YELLOW): IntArray {
        val px = IntArray(w * h) { WHITE }
        fun fill(l: Int, t: Int, r: Int, b: Int, c: Int) { for (y in t..b) for (x in l..r) px[y * w + x] = c }
        fill(50, 40, 329, 99, plateColor)
        for (y in listOf(50, 57, 64, 74, 81, 88)) fill(60, y, 85, y + 2, INK) // 대 / 구 (작은 글자 획)
        for (k in 0 until 7) fill(100 + k * 30, 48, 112 + k * 30, 92, INK) // 80배5855
        fill(53, 65, 58, 72, BOLT); fill(321, 65, 326, 72, BOLT)
        return px
    }

    @Test fun 글자줄만_잡혀도_노란판_전체() {
        // OCR 칸은 '80배 5855' 부분만 (x 100..310)
        assertEquals(listOf(50, 40, 329, 99), PlateColor.yellowBounds(scene(), 400, 160, 100, 48, 310, 92)!!.toList())
    }

    @Test fun 노란판이_아니면_없음() {
        assertNull(PlateColor.yellowBounds(scene(plateColor = 0xF2F2F2), 400, 160, 100, 48, 310, 92))
        assertNull(PlateColor.yellowBounds(scene(plateColor = 0x2E7D32), 400, 160, 100, 48, 310, 92))
    }

    // ── 노란 판을 여러 여백으로 읽은 결과 고르기 ──
    private val ocr = "한진택배\nKIA\n80버 5855"

    @Test fun 지역명과_한글을_인식기로_고침() {
        // 실제 사진: 노란 판 전체를 잘라 읽으면 '대구80배5855' (확신 0.91~0.99)
        val res = listOf("대구80배5855" to 0.978f, "대구80배5855" to 0.995f, "대구80배5855" to 0.914f)
        assertEquals("대구80배5855", ShotText.yellowPick("80버5855", ocr, res))
        assertEquals("대구80배5855", ShotText.read("대구80배5855\n" + ocr.replace("5855", ""), false, false).plate)
    }

    @Test fun 인식기가_확신없으면_한글만_고침() {
        // 여백 없이 자르면 '인천' 처럼 지역명을 지어냄(확신 0.39) → 안 씀
        assertEquals("80배5855", ShotText.yellowPick("80버5855", ocr, listOf("인천80배5855" to 0.39f, "대구80배5855" to 0.95f)))
        assertEquals("80배5855", ShotText.yellowPick("80버5855", ocr, emptyList()))
        // 이미 영업용 한글이면 그대로
        assertNull(ShotText.yellowPick("80배5855", ocr, emptyList()))
    }

    @Test fun 인식기가_다른_숫자면_안씀() {
        val res = listOf("대구81배5855" to 0.95f, "대구81배5855" to 0.95f)
        assertEquals("80배5855", ShotText.yellowPick("80버5855", ocr, res))
        // 뒤 4자리가 OCR에 없으면 안 씀
        assertNull(ShotText.yellowPick(null, "80 5855", listOf("대구80배5856" to 0.99f, "대구80배5856" to 0.99f)))
    }

    @Test fun OCR이_번호판을_못읽었으면_인식기_결과() {
        val res = listOf("대구80배5855" to 0.9f, "대구80배5855" to 0.85f)
        assertEquals("대구80배5855", ShotText.yellowPick(null, "80 5855", res))
    }
}
