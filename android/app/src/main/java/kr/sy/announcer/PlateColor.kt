package kr.sy.announcer

/**
 * 노란 번호판(영업용·택배) 찾기. 순수 코드 (픽셀 배열만 씀) → PlateColorTest 로 확인.
 *
 * 왜: 글자 읽기(OCR)는 번호판 줄을 '80버 5855' 부분만 잡아서, 왼쪽에 작게 위아래로 쌓인 지역명('대/구')이 잘림.
 * 그 칸으로 자른 사진을 전용 인식기에 주면 지역명이 없고 한글도 흔들림(배↔버). 노란 판 전체를 잘라 주면
 * '대구80배5855' 를 높은 확신으로 읽음 (2026-12-21 실제 사진으로 확인).
 */
object PlateColor {
    fun isYellow(c: Int): Boolean {
        val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
        return r > 140 && g > 110 && b < r * 0.6 && b < g * 0.7 && kotlin.math.abs(r - g) < 90
    }

    /**
     * 글자 줄 칸(l, t, r, b — 픽셀 배열 좌표)이 노란 판 위에 있으면 그 노란 판 전체 범위 [l, t, r, b]. 아니면 null.
     * 칸 안 세로줄의 노란색 비율로 옆으로 넓히고(나사·글자 틈은 조금 건너뜀), 그 폭에서 가로줄 비율로 위아래를 넓힘.
     */
    fun yellowBounds(px: IntArray, w: Int, h: Int, l0: Int, t0: Int, r0: Int, b0: Int): IntArray? {
        val l = l0.coerceIn(0, w - 1); val r = r0.coerceIn(l, w - 1)
        val t = t0.coerceIn(0, h - 1); val b = b0.coerceIn(t + 1, h)
        val bandH = b - t
        if (bandH < 2 || r - l < 4) return null
        fun colFrac(x: Int): Float { var n = 0; for (y in t until b) if (isYellow(px[y * w + x])) n++; return n.toFloat() / bandH }
        var inBox = 0f; for (x in l..r) inBox += colFrac(x)
        if (inBox / (r - l + 1) < 0.35f) return null
        val gap = maxOf(2, (bandH * 0.4f).toInt())
        var left = l; run { var miss = 0; var x = l; while (x > 0 && miss <= gap) { x--; if (colFrac(x) >= 0.25f) { left = x; miss = 0 } else miss++ } }
        var right = r; run { var miss = 0; var x = r; while (x < w - 1 && miss <= gap) { x++; if (colFrac(x) >= 0.25f) { right = x; miss = 0 } else miss++ } }
        fun rowFrac(y: Int): Float { var n = 0; for (x in left..right) if (isYellow(px[y * w + x])) n++; return n.toFloat() / (right - left + 1) }
        var top = t; while (top > 0 && rowFrac(top - 1) >= 0.3f) top--
        var bottom = b - 1; while (bottom < h - 1 && rowFrac(bottom + 1) >= 0.3f) bottom++
        return intArrayOf(left, top, right, bottom)
    }

    /** 노란 판을 자를 여백 (판 폭·높이 비율). 여백 0 은 지역명을 지어내기도 해서 안 씀 */
    val PADS = listOf(0.02f to 0.08f, 0.04f to 0.15f, 0.06f to 0.25f)
}
