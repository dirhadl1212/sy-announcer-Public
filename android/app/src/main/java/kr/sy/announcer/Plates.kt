package kr.sy.announcer

/** 한국 차량 번호판 찾기 / 표시 / 읽기 */
object Plates {
    private const val REGION =
        "서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충북|충남|전북|전남|경북|경남|제주"
    private val FIND = Regex("(?<!\\d)(?:(?:$REGION)\\s?)?\\d{2,3}\\s?[가-힣]\\s?\\d{4}(?!\\d)")
    private val FULL = Regex("^($REGION)?(\\d{2,3})([가-힣])(\\d{4})$")
    private val SPACES = Regex("\\s+")
    private val DIGIT = arrayOf("공", "일", "이", "삼", "사", "오", "육", "칠", "팔", "구")

    fun find(text: CharSequence?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        return FIND.findAll(text).map { it.value.replace(SPACES, "") }.toList()
    }

    fun normalize(s: String) = s.replace(SPACES, "")

    fun isPlate(s: String) = FULL.matches(normalize(s))

    /** "83머4472" → "83머 4472" */
    fun pretty(p: String?): String {
        if (p == null) return ""
        val m = FULL.matchEntire(p) ?: return p
        val (region, a, h, b) = m.destructured
        return (if (region.isNotEmpty()) "$region " else "") + "$a$h $b"
    }

    /** "83머4472" → "팔삼 머, 사사칠이" */
    fun spoken(p: String): String {
        val m = FULL.matchEntire(p) ?: return p
        val (region, a, h, b) = m.destructured
        fun spell(d: String) = d.map { DIGIT[it - '0'] }.joinToString("")
        return (if (region.isNotEmpty()) "$region " else "") + "${spell(a)} $h, ${spell(b)}"
    }
}
