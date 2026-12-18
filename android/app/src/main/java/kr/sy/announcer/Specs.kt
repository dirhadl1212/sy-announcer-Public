package kr.sy.announcer

/**
 * 차량 제원 계산 — 카호스 화면에 이미 보이는 글(차종 이름·차대번호)만으로 엔진·오일·미션 등을 채움.
 * 카호스가 유료로 잠가 둔 아래쪽 제원 칸을 '성열카 매니저' 오버레이에 대신 띄우기 위한 것.
 *
 * - 연료·배기량·구동방식·연식은 차종 이름/차대번호에서 바로 뽑으므로 거의 모든 차에 나옴.
 * - 엔진(코드/출력)·엔진오일(규격·용량)·미션·미션오일은 차종마다 다르므로 아래 표(ENTRIES)에
 *   확인된 차종부터 하나씩 채워 넣는다. 확인 안 된 차는 비워 두고(틀린 품번/규격이 더 위험),
 *   공개 자료로 확인되는 대로 ENTRIES에 추가한다.
 *
 * 품번/규격 출처: 현대모비스 부품몰·제조사 공개 제원. 카호스 구독과 무관한 공개 정보만 사용.
 */
object Specs {

    data class Spec(
        val maker: String? = null,       // 제조사 (현대/기아 등)
        val model: String? = null,       // 차종 표시 이름
        val fuel: String? = null,        // 연료
        val displacement: String? = null,// 배기량
        val drive: String? = null,       // 구동방식
        val year: String? = null,        // 연식(차대번호 기준)
        val engine: String? = null,      // 엔진 (코드·배기량·출력)
        val engineOil: String? = null,   // 엔진오일 규격·교환량
        val mission: String? = null,     // 변속기
        val missionOil: String? = null   // 미션오일 규격
    ) {
        /** 값이 있는 항목만 (라벨, 값) 순서대로 */
        fun rows(): List<Pair<String, String>> = buildList {
            engine?.let { add("엔진" to it) }
            engineOil?.let { add("엔진오일" to it) }
            mission?.let { add("미션" to it) }
            missionOil?.let { add("미션오일" to it) }
            drive?.let { add("구동방식" to it) }
            fuel?.let { if (engine == null) add("연료" to it) }
            displacement?.let { if (engine == null) add("배기량" to "${it}L") }
            year?.let { add("연식" to it) }
        }

        fun isBlank() = rows().isEmpty()
    }

    /** 차대번호(VIN) — 한국차(K로 시작) 17자리. \b는 한글 옆에서 엔진마다 다르게 동작하므로 쓰지 않고
     *  앞뒤가 영문·숫자가 아닌 경우만(한글·구두점·문자열 끝) 매칭 */
    private val VIN = Regex("(?<![A-Z0-9])K[A-HJ-NPR-Z0-9]{16}(?![A-Z0-9])")
    private val DISP = Regex("(?<!\\d)([1-6]\\.[0-9])(?!\\d)")

    private val FUELS = listOf(
        "가솔린" to listOf("가솔린", "gasoline"),
        "디젤" to listOf("디젤", "diesel"),
        "LPG" to listOf("lpg", "lpi", "엘피지"),
        "하이브리드" to listOf("하이브리드", "hybrid", "hev"),
        "전기" to listOf("전기차", "전기", "electric")
    )

    private val MAKERS = listOf("제네시스", "현대", "기아", "쉐보레", "르노", "쌍용", "KG", "삼성", "지엠")

    /**
     * 화면 글 전체에서 제원을 뽑는다. 차종 이름도 차대번호도 안 보이면 null(제원 칸 숨김).
     */
    fun from(screenText: String): Spec? {
        val raw = screenText
        val flat = raw.lowercase().replace(" ", "")
        val vin = VIN.find(raw.replace(" ", ""))?.value

        val fuel = FUELS.firstOrNull { (_, keys) -> keys.any { flat.contains(it.replace(" ", "")) } }?.first
        val disp = DISP.find(raw)?.groupValues?.get(1)
        val drive = parseDrive(flat)
        val year = vin?.let { vinYear(it) }
        val maker = MAKERS.firstOrNull { raw.contains(it) }

        // 차종 이름/차대번호 둘 다 없고 연료·배기량도 없으면 이 화면은 차량 상세가 아님
        if (vin == null && maker == null && fuel == null && disp == null) return null

        val base = Spec(
            maker = maker, fuel = fuel, displacement = disp, drive = drive, year = year
        )
        val cur = curated(flat, disp, fuel)
        return if (cur != null) base.copy(
            model = cur.model, engine = cur.engine, engineOil = cur.engineOil,
            mission = cur.mission, missionOil = cur.missionOil,
            // 확정 제원이 있으면 그 쪽 구동방식을 우선(없으면 화면에서 뽑은 것)
            drive = cur.drive ?: base.drive
        ) else base
    }

    private fun parseDrive(flat: String): String? = when {
        flat.contains("awd") -> "AWD(상시 4륜)"
        flat.contains("4wd") || flat.contains("4매틱") -> "4WD"
        flat.contains("e-4wd") || flat.contains("e4wd") -> "e-4WD"
        flat.contains("2wd") || flat.contains("fwd") -> "전륜(2WD)"
        flat.contains("rwd") || flat.contains("후륜") -> "후륜(RWD)"
        else -> null
    }

    /** 차대번호 10번째 자리 = 연식 코드 (2010~2026) */
    private fun vinYear(vin: String): String? {
        if (vin.length < 10) return null
        val map = mapOf(
            'A' to 2010, 'B' to 2011, 'C' to 2012, 'D' to 2013, 'E' to 2014, 'F' to 2015,
            'G' to 2016, 'H' to 2017, 'J' to 2018, 'K' to 2019, 'L' to 2020, 'M' to 2021,
            'N' to 2022, 'P' to 2023, 'R' to 2024, 'S' to 2025, 'T' to 2026
        )
        return map[vin[9]]?.let { "${it}년식" }
    }

    // --- 확인된 차종 제원표 (공개 자료 기준). keys가 모두 화면에 있으면 적용 ---
    private data class Entry(
        val keys: List<String>,
        val model: String,
        val engine: String? = null,
        val engineOil: String? = null,
        val mission: String? = null,
        val missionOil: String? = null,
        val drive: String? = null
    )

    private val ENTRIES = listOf(
        // 그랜저 HG 3.0 가솔린 (람다 II 3.0 GDI, G6DG)
        Entry(
            keys = listOf("그랜저", "hg", "3.0", "가솔린"),
            model = "그랜저 HG 3.0 가솔린",
            engine = "람다 II 3.0 GDI (G6DG) · 2,999cc · 약 265마력",
            engineOil = "5W-30 · 약 5.2L (전량 약 5.7L)",
            mission = "6단 자동변속기",
            missionOil = "현대 순정 ATF SP-IV",
            drive = "전륜(2WD)"
        )
    )

    private fun curated(flat: String, disp: String?, fuel: String?): Entry? =
        ENTRIES.firstOrNull { e -> e.keys.all { flat.contains(it.lowercase().replace(" ", "")) } }
}
