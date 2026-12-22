package kr.sy.announcer.caller

/**
 * 연락처 이름 만들기 — 사장님이 원래 저장하던 방식 그대로.
 *   K3 0474, DN8 1866, QM6 2127   (차 이름이 숫자로 끝나면 한 칸 띄움)
 *   스파크1883, 쏘렌토0907, 모닝5561 (그 밖에는 붙여 씀)
 *   AD1842, LF0544, TL0395, HG4304  (세대 코드가 있으면 코드만)
 *   쏘렌토R0180, 니로HEV2117, 포터EV2326, 스포R0706
 * '더 뉴', '올 뉴', '디 올 뉴' 같은 앞 수식어와 회사 이름은 뺀다.
 *
 * 카호스 화면에서 차번호 주변 글(snippet)을 받아, 차번호에 가장 가까운 차 이름을 찾는다.
 */
object CarName {
    private val MODELS = listOf(
        // 현대
        "아반떼", "쏘나타", "소나타", "그랜저", "그랜져", "투싼", "싼타페", "산타페", "팰리세이드", "코나", "베뉴", "캐스퍼",
        "스타렉스", "스타리아", "포터", "아이오닉5", "아이오닉6", "아이오닉", "i30", "i40", "엑센트", "베르나", "벨로스터",
        "에쿠스", "제네시스", "맥스크루즈", "베라크루즈", "트라제", "테라칸", "갤로퍼", "마이티", "쏠라티", "넥쏘", "리베로", "ix35", "ix",
        "G70", "G80", "G90", "GV60", "GV70", "GV80", "EQ900",
        // 기아
        "모닝", "레이", "K3", "K5", "K7", "K8", "K9", "니로", "셀토스", "스포티지", "쏘렌토", "모하비", "카니발", "쏘울",
        "스토닉", "스팅어", "봉고3", "봉고", "뉴카렌스", "카렌스", "오피러스", "로체", "포르테", "프라이드", "EV3", "EV6", "EV9",
        "타스만", "레이EV",
        // 쉐보레(GM)
        "스파크", "마티즈", "아베오", "크루즈", "말리부", "트랙스", "트레일블레이저", "올란도", "캡티바", "윈스톰", "임팔라",
        "라세티", "젠트라", "토스카", "다마스", "라보", "이쿼녹스", "콜로라도", "트래버스",
        // 르노
        "SM3", "SM5", "SM6", "SM7", "QM3", "QM5", "QM6", "XM3", "아르카나", "그랑콜레오스", "클리오",
        // 쌍용·KG
        "티볼리", "코란도스포츠", "코란도", "렉스턴스포츠", "렉스턴", "무쏘", "체어맨", "토레스", "액티언", "카이런", "로디우스",
    ).sortedByDescending { it.length }

    /**
     * 사장님이 세대 코드로 부르는 차 → 코드만 씀. 카호스는 "싼타페 더 프라임 (DM)" 처럼 괄호에 코드를 붙임.
     * (쏘렌토 UM·MQ4, K5 DL3, G80 DH 처럼 여기 없는 건 차 이름 그대로)
     */
    private val GEN = mapOf(
        "아반떼" to setOf("AD", "MD", "HD", "CN7", "XD"),
        "쏘나타" to setOf("LF", "YF", "NF", "EF", "DN8"),
        "그랜저" to setOf("HG", "IG", "TG", "GN7"),
        "투싼" to setOf("TL", "NX4"),
        "싼타페" to setOf("DM", "TM", "MX5", "CM"),
        "제네시스" to setOf("BH", "DH"),
        "에쿠스" to setOf("VI"),
        "스포티지" to setOf("QL"),
    )

    /** '제네시스' 바로 뒤의 차 이름 (G70·G80·G90·GV60·GV70·GV80·EQ900) */
    private val GENESIS = Regex("^[\\s(\\-]*(?:더\\s?뉴\\s?|디\\s?올\\s?뉴\\s?|올\\s?뉴\\s?)?(GV\\d{2}|G\\d{2}|EQ900)(?![0-9A-Za-z])", RegexOption.IGNORE_CASE)

    private val ALIAS = mapOf("소나타" to "쏘나타", "그랜져" to "그랜저", "산타페" to "싼타페")

    /** 차번호 주변 글에서 짧은 차 이름 (못 찾으면 null) */
    fun shortModel(snippet: String, plate: String): String? {
        val s = snippet.replace(Regex("\\s+"), " ")
            .replace(Regex("봉고\\s?(Ⅲ|III|3)"), "봉고3") // 카호스 '봉고Ⅲ' → 사장님 방식 '봉고3 5855'
        if (s.isBlank()) return null
        // 차번호가 화면 여러 곳(탭 제목·목록·상세)에 나오므로 가장 가까운 곳 기준
        val plates = plateRanges(s, plate)
        val centers = if (plates.isEmpty()) listOf(s.length / 2) else plates.map { it.first }
        var best: Pair<Int, String>? = null // (거리, 모델)
        var bestAt = -1
        val taken = ArrayList<IntRange>() // 긴 이름이 차지한 자리 (트레일블레이저 안의 '레이' 제외)
        for (m in MODELS) {
            var i = s.indexOf(m, ignoreCase = true)
            while (i >= 0) {
                val before = if (i > 0) s[i - 1] else ' '
                val after = s.getOrElse(i + m.length) { ' ' }
                // K3 가 SK3 · K30 같은 글 안에 들어 있는 경우는 제외
                val okBefore = !(m[0].isLetterOrDigit() && m[0].code < 128 && before.code < 128 && before.isLetterOrDigit())
                val okAfter = !(m.last().isDigit() && after.isDigit())
                // 차번호 안의 글자(예: 83레4472 의 '레')와 겹치는 건 제외
                val inPlate = plates.any { i <= it.last && i + m.length > it.first }
                val range = i until i + m.length
                val inLonger = taken.any { it.first <= range.first && range.last <= it.last }
                if (okBefore && okAfter && !inPlate) taken.add(range)
                if (okBefore && okAfter && !inPlate && !inLonger) {
                    val d = centers.minOf { kotlin.math.abs(i - it) }
                    if (best == null || d < best.first || (d == best.first && m.length > best.second.length)) {
                        best = d to m; bestAt = i
                    }
                }
                i = s.indexOf(m, i + 1, ignoreCase = true)
            }
        }
        val (_, raw) = best ?: return null
        val model = ALIAS[raw] ?: raw
        var rest = s.substring(bestAt + raw.length).trimStart(' ', '[', '-', '_', '/')
        if (model == "포터" || model == "봉고") rest = rest.removePrefix("2").removePrefix("II").removePrefix("Ⅱ").trimStart()
        // 카호스는 '제네시스 GV80', '제네시스 (G80)' 처럼 회사 이름 뒤에 차 이름을 씀 → GV80·G80 처럼 세분화 (사장님 2026-12-22)
        if (model == "제네시스") GENESIS.find(rest)?.let { return it.groupValues[1].uppercase() }

        // 세대 코드: 바로 뒤(아반떼 AD) 또는 그 차 이름 칸의 괄호 안(LF 쏘나타 (LF), 스포티지 더 볼드 (QL))
        val codes = GEN[model].orEmpty()
        val head = rest.substringBefore(')').take(30) // 이 차 이름 칸만 (다음 칸으로 넘어가지 않게)
        val words = Regex("[A-Za-z0-9]+").findAll(head).map { it.value.uppercase() }.toList()
        // 카호스는 "LF 쏘나타 (LF)" 처럼 코드를 앞에 쓰기도 함
        val before = s.substring(maxOf(0, bestAt - 5), bestAt).trim().uppercase()
        (words.firstOrNull { it in codes } ?: codes.firstOrNull { before.endsWith(it) })?.let { return it }
        if (model == "투싼" && rest.startsWith("ix", true)) return "ix"
        rest = rest.trimStart('(')
        return when {
            rest.startsWith("하이브리드") || rest.startsWith("HEV", true) || rest.startsWith("HYBRID", true) -> model + "HEV"
            model == "스포티지" && rest.startsWith("R", true) && !rest.getOrElse(1) { ' ' }.isLetter() -> "스포R"
            model == "쏘렌토" && rest.startsWith("R", true) && !rest.getOrElse(1) { ' ' }.isLetter() -> "쏘렌토R"
            model == "포터" && rest.startsWith("EV", true) -> "포터EV"
            else -> model
        }
    }

    /** 글 안에서 차번호 자리 (83머 4472 처럼 띄어 쓴 것도) */
    private fun plateRanges(s: String, plate: String): List<IntRange> {
        val re = Regex(plate.toCharArray().joinToString("\\s?") { Regex.escape(it.toString()) })
        return re.findAll(s).map { it.range }.toList()
    }

    /** 연락처 이름. 차 이름을 못 찾으면 null (엉뚱한 이름으로 저장하지 않음) */
    fun contactName(snippet: String, plate: String): String? {
        val last4 = Regex("(\\d{4})$").find(plate)?.value ?: return null
        val m = shortModel(snippet, plate) ?: return null
        return if (m.last().isDigit()) "$m $last4" else "$m$last4"
    }
}
