package kr.sy.announcer

/** 한국 차량 번호판 찾기 / 표시 / 읽기 */
object Plates {
    const val REGION =
        "서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충북|충남|전북|전남|경북|경남|제주"
    private val FIND = Regex("(?<!\\d)(?:(?:$REGION)\\s?)?\\d{2,3}\\s?[가-힣]\\s?\\d{4}(?!\\d)")
    private val FULL = Regex("^($REGION)?(\\d{2,3})([가-힣])(\\d{4})$")
    private val SPACES = Regex("\\s+")
    private val DIGIT = arrayOf("공", "일", "이", "삼", "사", "오", "육", "칠", "팔", "구")

    fun find(text: CharSequence?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        return FIND.findAll(text).map { it.value.replace(SPACES, "") }.toList()
    }

    /** (글 속 위치, 차번호) */
    fun findAt(text: CharSequence): List<Pair<Int, String>> =
        FIND.findAll(text).map { it.range.first to it.value.replace(SPACES, "") }.toList()

    fun normalize(s: String) = s.replace(SPACES, "")

    fun isPlate(s: String) = FULL.matches(normalize(s))

    /** 앞에 지역명(대구 등)이 붙은 번호판인지 */
    fun hasRegion(p: String) = FULL.matchEntire(normalize(p))?.groupValues?.get(1)?.isNotEmpty() == true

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

/** 전화번호 찾기 / 표시 */
object Phones {
    // 휴대폰(010 등)은 하이픈 없어도, 일반전화는 하이픈 있을 때만
    private val FIND = Regex("(?<!\\d)(?:01[016789][-.\\s]?\\d{3,4}[-.\\s]?\\d{4}|0(?:2|[3-6][1-5]|70)-\\d{3,4}-\\d{4})(?!\\d)")

    fun find(text: CharSequence?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        return FIND.findAll(text).map { it.value.filter(Char::isDigit) }.toList()
    }

    /** (글 속 위치, 번호) */
    fun findAt(text: CharSequence): List<Pair<Int, String>> =
        FIND.findAll(text).map { it.range.first to it.value.filter(Char::isDigit) }.toList()

    fun isPhone(s: String) = s.length in 9..11 && s.startsWith("0") && s.all(Char::isDigit)

    fun pretty(d: String?): String {
        if (d == null) return ""
        return when {
            d.startsWith("02") && d.length == 9 -> "${d.take(2)}-${d.substring(2, 5)}-${d.takeLast(4)}"
            d.startsWith("02") && d.length == 10 -> "${d.take(2)}-${d.substring(2, 6)}-${d.takeLast(4)}"
            d.length == 10 -> "${d.take(3)}-${d.substring(3, 6)}-${d.takeLast(4)}"
            d.length == 11 -> "${d.take(3)}-${d.substring(3, 7)}-${d.takeLast(4)}"
            else -> d
        }
    }
}
