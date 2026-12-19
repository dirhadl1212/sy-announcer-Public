package kr.sy.announcer

/**
 * 차량 제원 계산 — 카호스 화면에 이미 보이는 글(차종 이름·제조일자·차대번호)만으로 엔진오일 등을 채움.
 * 카호스가 유료로 잠가 둔 제원 칸을 '성열카 매니저' 오버레이로 대신 띄우기 위한 것.
 *
 * ※ 휴대폰·태블릿 카호스 '앱'의 차량 정보 탭은 연료·배기량·차대번호까지 잠금칸 뒤로 숨어 있어
 *   화면에 남는 건 '원부 차명(차종)'과 '제조일자' 정도다. 그래서 두 가지 방법을 함께 쓴다:
 *   1) 차명 + 제조일자(연식) → 세대 추정 → 세대별 엔진오일(배기량별 용량 묶어서) : 앱 화면용(MODEL_SPECS)
 *   2) 차명 + 연료 + 배기량(화면에 보일 때) → 정확한 1건 : PC 웹/상세 화면용(ENTRIES)
 *
 * 엔진오일 규격·용량은 모두 제조사 공개 제원/공개 자료 기준. 카호스 구독과 무관한 공개 사실만 사용.
 */
object Specs {

    data class Spec(
        val maker: String? = null,       // 제조사 (현대/기아 등)
        val model: String? = null,       // 차종 표시 이름(세대 포함)
        val fuel: String? = null,        // 연료
        val displacement: String? = null,// 배기량
        val drive: String? = null,       // 구동방식
        val year: String? = null,        // 연식(차대번호/제조일자 기준)
        val engine: String? = null,      // 엔진 (코드·배기량·출력)
        val engineOil: String? = null,   // 엔진오일 규격·교환량
        val mission: String? = null,     // 변속기
        val missionOil: String? = null   // 미션오일 규격
    ) {
        /** 값이 있는 항목만 (라벨, 값) 순서대로 — 오버레이가 이 순서로 보여 줌 */
        fun rows(): List<Pair<String, String>> = buildList {
            model?.let { add("차종" to it) }
            year?.let { add("연식" to it) }
            engine?.let { add("엔진" to it) }
            engineOil?.let { add("엔진오일" to it) }
            mission?.let { add("미션" to it) }
            missionOil?.let { add("미션오일" to it) }
            drive?.let { add("구동방식" to it) }
            fuel?.let { if (engine == null) add("연료" to it) }
            displacement?.let { if (engine == null) add("배기량" to "${it}L") }
        }

        fun isBlank() = rows().isEmpty()
    }

    /** 차대번호(VIN) — 한국차(K로 시작) 17자리. \b는 한글 옆에서 엔진마다 다르게 동작하므로 쓰지 않고
     *  앞뒤가 영문·숫자가 아닌 경우만(한글·구두점·문자열 끝) 매칭 */
    private val VIN = Regex("(?<![A-Z0-9])K[A-HJ-NPR-Z0-9]{16}(?![A-Z0-9])")
    private val DISP = Regex("(?<!\\d)([1-6]\\.[0-9])(?!\\d)")
    /** 제조일자·등록연월일: 2015.04.27 / 2015-04 / 2015.4 등 → 연·월 */
    private val YM = Regex("(20[0-2][0-9])[.\\-/\\s]?\\s?(0?[1-9]|1[0-2])?")

    private val FUELS = listOf(
        "가솔린" to listOf("가솔린", "gasoline"),
        "디젤" to listOf("디젤", "diesel"),
        "LPG" to listOf("lpg", "lpi", "엘피지"),
        "하이브리드" to listOf("하이브리드", "hybrid", "hev"),
        "전기" to listOf("전기차", "전기", "electric")
    )

    private val MAKERS = listOf("제네시스", "현대", "기아", "쉐보레", "르노", "쌍용", "KG", "삼성", "지엠")

    /**
     * 화면 글 전체에서 제원을 뽑는다. 차종 이름도 차대번호도 연료·배기량도 안 보이면 null(제원 칸 숨김).
     */
    fun from(screenText: String): Spec? {
        val raw = screenText
        val flat = raw.lowercase().replace(" ", "")
        val vin = VIN.find(raw.replace(" ", ""))?.value

        val fuel = FUELS.firstOrNull { (_, keys) -> keys.any { flat.contains(it.replace(" ", "")) } }?.first
        val disp = DISP.find(raw)?.groupValues?.get(1)
        val drive = parseDrive(flat)
        val ym = manufactureYm(raw)
        val year = vin?.let { vinYear(it) } ?: ym?.let { "${it / 100}년식(제조)" }
        val maker = MAKERS.firstOrNull { raw.contains(it) }

        // 차명(제원표에 있는 차종) 매칭
        val modelGen = MODEL_SPECS.firstOrNull { e -> e.keys.all { flat.contains(it.lowercase().replace(" ", "")) } && e.inRange(ym) }
            ?: MODEL_SPECS.firstOrNull { e -> e.keys.all { flat.contains(it.lowercase().replace(" ", "")) } }

        // 정확 매칭(연료·배기량까지 보이는 화면)
        val cur = curated(flat, disp, fuel)

        // 차명도 차대번호도 연료·배기량도 없으면 차량 상세 화면이 아님 → 숨김
        if (vin == null && maker == null && fuel == null && disp == null && modelGen == null) return null

        val base = Spec(maker = maker, fuel = fuel, displacement = disp, drive = drive, year = year)
        return when {
            cur != null -> base.copy(
                model = cur.model, engine = cur.engine, engineOil = cur.engineOil,
                mission = cur.mission, missionOil = cur.missionOil, drive = cur.drive ?: base.drive
            )
            modelGen != null -> base.copy(
                model = modelGen.model,
                engineOil = modelGen.oil,
                mission = modelGen.mission,
                drive = modelGen.drive ?: base.drive
            )
            else -> base
        }
    }

    private fun parseDrive(flat: String): String? = when {
        flat.contains("awd") -> "AWD(상시 4륜)"
        flat.contains("4wd") || flat.contains("4매틱") -> "4WD"
        flat.contains("e-4wd") || flat.contains("e4wd") -> "e-4WD"
        flat.contains("2wd") || flat.contains("fwd") -> "전륜(2WD)"
        flat.contains("rwd") || flat.contains("후륜") -> "후륜(RWD)"
        else -> null
    }

    /** 제조일자/등록연월일을 연·월(YYYYMM)로. 월을 못 읽으면 YYYY00. 없으면 null. */
    private fun manufactureYm(raw: String): Int? {
        // '제조일자' 또는 '등록연월일' 근처의 날짜를 우선
        val near = Regex("(?:제조일자|등록연월일|제작일자)[^0-9]{0,6}(20[0-2][0-9])[.\\-/\\s]?\\s?(0?[1-9]|1[0-2])?").find(raw)
        val m = near ?: YM.find(raw) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        if (y < 2000 || y > 2035) return null
        val mo = m.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
        return y * 100 + mo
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

    // ===========================================================================
    // 1) 차명 + 제조일자(세대) → 엔진오일  (앱 차량정보 탭용: 연료·배기량이 안 보여도 동작)
    //    oil 은 배기량별 용량을 한 줄에 묶어 표기. from~to 는 YYYYMM(포함), 0이면 제한 없음.
    //    출처: 제조사 공개 제원 / 다나와 DPG 공개표. keys 가 모두 화면에 있어야 매칭.
    // ===========================================================================
    private data class ModelGen(
        val keys: List<String>,
        val model: String,
        val oil: String,
        val from: Int = 0,
        val to: Int = 0,
        val mission: String? = null,
        val drive: String? = null
    ) {
        fun inRange(ym: Int?): Boolean {
            if (from == 0 && to == 0) return true
            if (ym == null) return false
            val v = if (ym % 100 == 0) ym + 6 else ym // 월을 모르면 연중으로 가정
            return (from == 0 || v >= from) && (to == 0 || v <= to)
        }
    }

    private val MODEL_SPECS = listOf(
        // ── 현대 그랜저 ──
        ModelGen(listOf("그랜저", "hg"), "그랜저 HG", "5W-30 · 2.4 약 4.6L / 3.0·3.3 약 5.2L / LPG 3.0 약 5.7L", mission = "6단 자동 · ATF SP-IV"),
        ModelGen(listOf("그랜저", "ig"), "그랜저 IG", "5W-30 · 2.4 약 4.8L / 3.0·3.3 약 6.5L / LPG 약 5.7L", mission = "자동 · ATF SP-IV"),
        ModelGen(listOf("그랜저", "gn7"), "그랜저 GN7", "0W-20 · 2.5 약 5.2L / 3.5 약 6.5L / HEV 1.6T", mission = "자동 · ATF SP-IV"),
        // 세대 글자(HG/IG/GN7)가 화면에 없을 때 — 제조일자로 세대 추정
        ModelGen(listOf("그랜저"), "그랜저 HG", "5W-30 · 2.4 약 4.6L / 3.0·3.3 약 5.2L / LPG 3.0 약 5.7L", to = 201611, mission = "6단 자동 · ATF SP-IV"),
        ModelGen(listOf("그랜저"), "그랜저 IG", "5W-30 · 2.4 약 4.8L / 3.0·3.3 약 6.5L / LPG 약 5.7L", from = 201612, to = 202210, mission = "자동 · ATF SP-IV"),
        ModelGen(listOf("그랜저"), "그랜저 GN7", "0W-20 · 2.5 약 5.2L / 3.5 약 6.5L / HEV 1.6T", from = 202211, mission = "자동 · ATF SP-IV"),
        ModelGen(listOf("그랜저"), "그랜저", "엔진오일 5W-30 (세대 미상 · 제조일자 확인 요망)"),
        // ── 현대 쏘나타 ──
        ModelGen(listOf("쏘나타", "dn8"), "쏘나타 DN8", "0W-20 · 2.0 약 4.1L / HEV 0W-16 약 4.3L", mission = "자동 · ATF SP-IV"),
        ModelGen(listOf("소나타", "dn8"), "쏘나타 DN8", "0W-20 · 2.0 약 4.1L / HEV 0W-16 약 4.3L"),
        ModelGen(listOf("쏘나타"), "쏘나타", "5W-30(구형)~0W-20(DN8) · 2.0 약 4.1~4.3L / LPG 약 4.0L"),
        ModelGen(listOf("소나타"), "쏘나타", "5W-30(구형)~0W-20(DN8) · 2.0 약 4.1~4.3L / LPG 약 4.0L"),
        // ── 현대 아반떼 ──
        ModelGen(listOf("아반떼", "cn7"), "아반떼 CN7", "0W-20 · 1.6 약 4.0L (스마트스트림)"),
        ModelGen(listOf("아반떼"), "아반떼", "5W-20/5W-30(구형)~0W-20(CN7) · 1.6 약 3.6~4.0L / 2.0 약 4.0L / 디젤 약 5.3L"),
        // ── 현대 SUV ──
        ModelGen(listOf("투싼"), "투싼", "가솔린 1.6 약 4.5L · 디젤 1.7 약 5.3L / 2.0 약 7.6L · 5W-30"),
        ModelGen(listOf("싼타페"), "싼타페", "가솔린 약 4.8L · 디젤 2.0 약 6.3L / 2.2 약 6.5L · 5W-30"),
        ModelGen(listOf("코나"), "코나", "가솔린 1.6 약 4.5L · 디젤 약 5.3L · 5W-30"),
        ModelGen(listOf("팰리세이드"), "팰리세이드", "디젤 2.2 약 6.5L · 가솔린 3.8 약 6.5L · 5W-30"),
        ModelGen(listOf("펠리세이드"), "팰리세이드", "디젤 2.2 약 6.5L · 가솔린 3.8 약 6.5L · 5W-30"),
        ModelGen(listOf("맥스크루즈"), "맥스크루즈", "디젤 약 6.3L · 5W-30 (ACEA C3)"),
        ModelGen(listOf("베라크루즈"), "베라크루즈", "가솔린 약 5.2L · 디젤 약 7.2L · 5W-30"),
        // ── 현대 소형/기타 ──
        ModelGen(listOf("i30"), "i30", "1.6 약 3.6L / 2.0 약 4.0L · 가솔린"),
        ModelGen(listOf("엑센트"), "엑센트", "1.4 약 3.5L / 1.6 약 3.6L · 디젤 약 5.3L"),
        ModelGen(listOf("아이오닉"), "아이오닉", "하이브리드 약 3.8L · (API SN/ACEA C2)"),
        ModelGen(listOf("베뉴"), "베뉴", "약 3.8L · (API SN PLUS)"),
        ModelGen(listOf("벨로스터"), "벨로스터", "GDI 약 3.6L / T-GDI 약 4.5L"),
        ModelGen(listOf("스타렉스"), "스타렉스", "디젤 약 7.4L · 5W-30 / LPG 약 5.1L"),
        ModelGen(listOf("포터"), "포터", "디젤 약 7.4L · 5W-30 (ACEA C3)"),
        // ── 제네시스 ──
        ModelGen(listOf("g80"), "제네시스 G80", "약 6.9L · 5W-30 (람다 3.3/3.8)"),
        ModelGen(listOf("g70"), "제네시스 G70", "2.0 약 5.7L 0W-30 / 3.3 약 6.9L 5W-30"),
        ModelGen(listOf("g90"), "제네시스 G90", "약 6.9L · 5W-30 (3.3T/3.8)"),
        ModelGen(listOf("eq900"), "제네시스 EQ900", "약 6.9L · 5W-30 (3.3T/3.8)"),
        // ── 기아 ──
        ModelGen(listOf("모닝"), "기아 모닝", "0W-20 · 1.0 약 2.9L / 터보 0W-30 약 3.6L"),
        ModelGen(listOf("레이"), "기아 레이", "0W-20 · 약 2.9L / 터보 약 3.2L"),
        ModelGen(listOf("k3"), "기아 K3", "0W-20/5W-30 · 1.6 약 3.6~4.0L"),
        ModelGen(listOf("k5"), "기아 K5", "2.0 약 4.3L 5W-20 / 2.0T 약 4.8L / 1.6T 약 4.5L / LPG 약 4.0L"),
        ModelGen(listOf("k7"), "기아 K7", "2.4 약 4.8L / 2.5 약 5.2L 0W-20 / 3.0·3.3 약 6.5L / LPG 약 5.7L"),
        ModelGen(listOf("k9"), "기아 K9", "약 5.7L 5W-30 (람다 3.3/3.8) / 5.0 약 7.2L"),
        ModelGen(listOf("스팅어"), "기아 스팅어", "2.0 약 5.7L / 3.3T 약 6.9L · 5W-30"),
        ModelGen(listOf("카니발"), "기아 카니발", "디젤 2.2 약 6.3L / 가솔린 3.5 약 6.5L · 5W-30"),
        ModelGen(listOf("쏘렌토"), "기아 쏘렌토", "디젤 2.0·2.2 약 6.3~6.5L / 가솔린 약 4.8L / HEV 1.6T · 5W-30"),
        ModelGen(listOf("소렌토"), "기아 쏘렌토", "디젤 2.0·2.2 약 6.3~6.5L / 가솔린 약 4.8L · 5W-30"),
        ModelGen(listOf("스포티지"), "기아 스포티지", "가솔린 1.6 약 4.5L · 디젤 약 5.3~7.6L · 5W-30"),
        ModelGen(listOf("셀토스"), "기아 셀토스", "0W-20/5W-30 · 1.6 약 4.0~4.5L"),
        ModelGen(listOf("쏘울"), "기아 쏘울", "약 3.6~4.0L · 1.6/2.0"),
        ModelGen(listOf("니로"), "기아 니로", "하이브리드 약 3.8L · (API SN/ACEA C2)"),
        ModelGen(listOf("스토닉"), "기아 스토닉", "가솔린 1.4 약 3.6L · 디젤 약 5.3L"),
        ModelGen(listOf("모하비"), "기아 모하비", "디젤 3.0 약 8.5L · 5W-30 (ACEA C3)"),
        ModelGen(listOf("봉고"), "기아 봉고", "디젤 약 7.4L · 5W-30 (ACEA C3)"),
        ModelGen(listOf("오피러스"), "기아 오피러스", "약 5.2L · 5W-20/5W-30 (3.3/3.8)"),
        ModelGen(listOf("프라이드"), "기아 프라이드", "가솔린 약 3.3L / 디젤 약 5.3L"),
        ModelGen(listOf("포르테"), "기아 포르테", "1.6 약 3.3L / 2.0 약 4.1L · 5W-20/5W-30"),
        // ── 수입: 브랜드 단위(앱 화면엔 연료가 안 보이므로 연료별을 한 줄에 묶음) ──
        ModelGen(listOf("bmw"), "BMW", "가솔린 LL-01(신형 LL-14/17 FE+) / 디젤 LL-04 · 5W-30(신형 0W-20~0W-30)"),
        ModelGen(listOf("벤츠"), "메르세데스-벤츠", "가솔린 MB 229.5(DPF 229.51/52) / 디젤 229.51/52 · 5W-30~5W-40"),
        ModelGen(listOf("메르세데스"), "메르세데스-벤츠", "가솔린 MB 229.5 / 디젤 229.51/52 · 5W-30~5W-40"),
        ModelGen(listOf("아우디"), "아우디", "가솔린 VW 504 00(구형 502 00) / 디젤 507 00(신형 509 00) · 5W-30~0W-20"),
        ModelGen(listOf("폭스바겐"), "폭스바겐", "가솔린 VW 504 00 / 디젤 507 00(신형 509 00) · 5W-30~0W-20"),
        ModelGen(listOf("쉐보레"), "쉐보레", "가솔린 GM dexos1 Gen3 0W-20(V6 5W-30) / 디젤 dexos2 5W-30"),
        ModelGen(listOf("지프"), "지프", "0W-20(구형 5W-20) · MS-6395 (펜타스타 3.6 약 5.7L)"),
        ModelGen(listOf("랭글러"), "지프 랭글러", "약 5.7L · 0W-20(~2017 5W-20) · MS-6395 (펜타스타 3.6)"),
        ModelGen(listOf("포드"), "포드", "5W-20/5W-30 · Ford WSS-M2C 규격"),
        ModelGen(listOf("토요타"), "토요타", "0W-20 (신형 하이브리드 0W-16) · API SP/ILSAC GF-6"),
        ModelGen(listOf("도요타"), "토요타", "0W-20 (신형 하이브리드 0W-16) · API SP/ILSAC GF-6"),
        ModelGen(listOf("렉서스"), "렉서스", "0W-20 (하이브리드 0W-16) · API SP/ILSAC GF-6"),
        ModelGen(listOf("혼다"), "혼다", "0W-20 · API SN/SP"),
        ModelGen(listOf("닛산"), "닛산", "0W-20(구형 5W-30) · API SN/SP"),
        ModelGen(listOf("인피니티"), "인피니티", "0W-20(VQ/VR V6 5W-30) · API SP"),
        ModelGen(listOf("마쯔다"), "마쯔다", "0W-20 (스카이액티브) · API SP"),
        ModelGen(listOf("마즈다"), "마쯔다", "0W-20 (스카이액티브) · API SP")
    )

    // ===========================================================================
    // 2) 차명 + 연료 + 배기량 → 정확한 1건  (연료·배기량이 보이는 상세 화면용)
    // ===========================================================================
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
