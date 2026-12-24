package kr.sy.announcer

/**
 * 카메라로 찍은 사진의 글자를 번호판·전화번호·계기판(주행거리)·그 밖으로 나눔.
 * 안드로이드 기능을 안 쓰는 순수 코드라 휴대폰 없이 테스트(ShotTextTest)로 확인함.
 */
object ShotText {
    /** 번호판에 쓰이는 한글 */
    const val PLATE_HANGUL = "가나다라마거너더러머버서어저고노도로모보소오조구누두루무부수우주아바사자배하허호육해공국합"

    /** 번호판 일부 (예: '가 3456', '12가') */
    private val PARTIAL = Regex("[$PLATE_HANGUL]\\s?\\d{4}(?!\\d)|(?<!\\d)\\d{2,3}\\s?[$PLATE_HANGUL](?![가-힣])")

    /** 계기판이 확실한 글자 (숫자를 못 읽었을 때 '계기판 못 읽음' 안내용) */
    private val DASH = Regex("(?i)\\bkm\\b|ODO|TRIP|r/min|rpm|x1000|㎞")


    class Shot(
        val plate: String?, val phone: String?, val km: String?,
        /** 주행거리를 'km' 바로 옆 숫자로 읽음 (false: 계기판 글자만 보고 큰 숫자를 고름 → 확인 필요) */
        val kmSure: Boolean = true,
        /** 계기판인데 숫자를 못 읽음 */
        val dashboard: Boolean,
        /** 번호판이 반만 읽힘 */
        val partialPlate: Boolean,
        /** 번호판 숫자만 읽히고 가운데 한글이 빠짐 (예: '14 2951') → 앞, 뒤 숫자 */
        val plateDigits: Pair<String, String>? = null,
        /** 번호판 숫자가 붙어서 한 덩어리로 읽힘 (예: 'KIA) 142951-') → 앞, 뒤 숫자. 번호판 전용 인식기가 맞다고 할 때만 씀 */
        val glued: Pair<String, String>? = null,
    ) {
        /** 번호판을 찍은 것 같은데 다 못 읽음 → 정비 사진으로 저장하면 안 됨 (다시 찍게) */
        val plateLike: Boolean get() = plate == null && (partialPlate || plateDigits != null || glued != null)
    }

    /**
     * @param carKnown 이미 어느 차인지 앎 (번호판을 찍었거나 플로팅 창에 차가 있음)
     * @param kmFilled 주행거리 칸이 이미 채워짐
     */
    fun read(text0: String, carKnown: Boolean, kmFilled: Boolean): Shot {
        val text = unscrew(text0)
        val phone = findPhone(text)
        // 번호판 글자로 쓰이는 한글만 (전화번호·글자 섞인 것을 차번호로 잘못 읽지 않게)
        fun ok(p: String) = Plates.isPlate(p) && p.dropLast(4).lastOrNull()?.let { it in PLATE_HANGUL } == true &&
            (phone == null || !phone.contains(p.filter(Char::isDigit).takeLast(4)))
        val plate = (Plates.find(text).map(Plates::normalize).firstOrNull(::ok) ?: twoRows(text)?.takeIf(::ok))
            ?.let { withRegion(it, text) }
        val partial = plate == null && PARTIAL.containsMatchIn(text)
        // 번호판(일부라도)·전화번호가 보이면 주행거리는 절대 안 읽음
        // 아직 차를 모르면 km 글자가 안 읽혀도 계기판 글자(연비·TRIP·℃ …)가 있을 때만 큰 숫자를 주행거리로 봄
        val digitsOnly = if (plate == null && phone == null && !partial) plateDigits(text) else null
        val odo = if (plate == null && phone == null && !partial && digitsOnly == null) odo(text) else null
        val km = odo?.first
        val glued = if (plate == null && phone == null && !partial && digitsOnly == null && km == null) gluedPlate(text) else null
        return Shot(plate, phone, km, kmSure = odo?.second ?: true, dashboard = km == null && plate == null && phone == null && DASH.containsMatchIn(text),
            partialPlate = partial, plateDigits = digitsOnly, glued = glued)
    }

    /** 번호판 양옆 나사·테두리를 글자로 읽은 것 (o, 0, e, ·, |  등) */
    private const val SCREW = "oOeQ0°•·.,:;'`|\\-"
    private val SCREWED = Regex("^[$SCREW]?(\\d{2,3}[가-힣]\\d{4})[$SCREW]?$")

    /**
     * 번호판만 크게 찍으면 양옆 나사를 글자로 읽음 (예: 'o399주1781o', '0399주17810')
     * → 숫자가 늘어나 번호판을 못 찾고 정비 사진으로 들어가던 문제 (2026-12-24 399주 1781).
     * 줄 전체가 '나사? + 번호판 + 나사?' 모양일 때만 나사 글자를 뺌.
     */
    fun unscrew(text: String): String = text.lines().joinToString("\n") { line ->
        val t = line.replace(Regex("\\s+"), "")
        val m = SCREWED.find(t) ?: return@joinToString line
        val p = m.groupValues[1]
        if (p == t || (p.length == 9 && p[0] == '0')) line else p
    }

    /** 영업용(노란) 번호판 한글: 바·사·아·자, 택배 '배' — 위에 지역명이 작게 있음 (예: 대구 80 / 배 5855) */
    private const val BUSINESS_HANGUL = "바사아자배"

    /**
     * 번호판 줄에 지역명이 안 붙어 읽혔으면 (작은 글씨라 따로 읽히거나 줄 순서가 바뀜) 다른 줄에서 찾아 붙임.
     *  - 한 줄이 지역명+앞 숫자 ('대구 80', '대구80배') 이면 어느 번호판이든
     *  - 한 줄이 지역명뿐이면 ('대구') 영업용 번호판일 때만 (자가용 새 번호판에는 지역명이 없음)
     * '대구광역시' 처럼 다른 글이 붙은 줄은 안 봄 (간판·스티커)
     */
    fun withRegion(plate: String, text: String): String {
        if (Plates.hasRegion(plate)) return plate
        val front = plate.dropLast(5); val hangul = plate.dropLast(4).last()
        val re = Regex("^[^0-9A-Za-z가-힣]{0,2}(${Plates.REGION})(\\d{2,3})?([가-힣])?[^0-9A-Za-z가-힣]{0,2}$")
        for (line in text.lines()) {
            val m = re.find(line.replace(Regex("\\s+"), "")) ?: continue
            val (region, digits, h) = m.destructured
            val fits = when {
                digits.isNotEmpty() -> digits == front && (h.isEmpty() || h[0] == hangul)
                else -> h.isEmpty() && hangul in BUSINESS_HANGUL
            }
            if (fits) return region + plate
        }
        return plate
    }

    /** 두 줄 번호판이 아래 줄 먼저 읽힘: '배 5855' 줄과 '대구 80' 줄을 합침 (지역명 없는 숫자 줄은 온도 등일 수 있어 안 씀) */
    fun twoRows(text: String): String? {
        val lines = text.lines().map { it.replace(Regex("\\s+"), "") }
        val bottom = lines.firstNotNullOfOrNull { Regex("^([$PLATE_HANGUL])(\\d{4})$").find(it) } ?: return null
        val top = lines.firstNotNullOfOrNull { Regex("^(${Plates.REGION})(\\d{2,3})$").find(it)?.takeIf { m -> okFront(m.groupValues[2]) } } ?: return null
        return top.groupValues[1] + top.groupValues[2] + bottom.groupValues[1] + bottom.groupValues[2]
    }

    /**
     * 글자 읽기(OCR)가 번호판을 다 읽었을 때 전용 인식기 결과로 바꿀지.
     *  - 같은 번호에 지역명만 더 읽었으면 (택배·영업용 '대구 80배5855') 보통 확신(0.6)으로도 받음
     *  - 한글이 다르면 아주 확신할 때(0.9)만, 뒤 4자리가 같아야 함
     */
    fun modelFix(ocrPlate: String, model: String?, conf: Float): String? {
        if (model == null || model == ocrPlate) return null
        if (Plates.hasRegion(model) && !Plates.hasRegion(ocrPlate) && model.endsWith(ocrPlate) && conf >= 0.6f) return model
        if (conf >= 0.9f && model.takeLast(4) == ocrPlate.takeLast(4)) {
            // 지역명은 OCR이 읽은 것을 남김
            val region = Regex("^(${Plates.REGION})").find(ocrPlate)?.value.orEmpty()
            val m = if (Plates.hasRegion(model)) model else region + model
            return m.takeIf { it != ocrPlate }
        }
        return null
    }

    /** 노란 판에서 잘못 읽히는 한글 → 영업용 한글 (ㅐ·ㅏ 를 ㅓ 로 읽음: '배'→'버') */
    private val BUSINESS_FIX = mapOf('버' to '배', '서' to '사', '어' to '아', '저' to '자')

    /**
     * 노란(영업용·택배) 번호판: 판 전체를 여러 여백으로 잘라 전용 인식기로 읽은 결과들로 번호를 정함.
     *  - 확신 0.8 이상이고 뒤 4자리가 OCR 글자에도 있는 결과가 2번 이상 똑같으면 그것 (지역명 '대구' 포함)
     *  - OCR이 번호판을 다 읽었으면 숫자가 같아야 함 (지역명·한글만 고침)
     *  - 그런 결과가 없으면 OCR 번호판의 한글만 영업용 한글로 고침 (80버 → 80배)
     * 바꿀 게 없으면 null
     */
    fun yellowPick(ocrPlate: String?, ocrText: String, results: List<Pair<String, Float>>): String? {
        val good = results.filter { it.second >= 0.8f }.mapNotNull { acceptModel(it.first, ocrText) }
        val digitsOf = { p: String -> p.filter(Char::isDigit) }
        val cand = good.groupingBy { it }.eachCount().filter { it.value >= 2 }.maxByOrNull { it.value }?.key
            ?.takeIf { it.dropLast(4).last() in BUSINESS_HANGUL }
            ?.takeIf { ocrPlate == null || digitsOf(it) == digitsOf(ocrPlate) }
        if (cand != null) {
            // OCR이 지역명을 읽었는데 인식기는 못 읽었으면 OCR 지역명 유지
            val region = if (!Plates.hasRegion(cand) && ocrPlate != null) Regex("^(${Plates.REGION})").find(ocrPlate)?.value.orEmpty() else ""
            return (region + cand).takeIf { it != ocrPlate }
        }
        if (ocrPlate == null) return null
        val i = ocrPlate.length - 5
        val h = ocrPlate[i]
        val fixed = BUSINESS_FIX[h] ?: return null
        return ocrPlate.substring(0, i) + fixed + ocrPlate.substring(i + 1)
    }

    /**
     * 한글이 빠지거나 번호판에 없는 글자로 읽힌 번호판: 한 줄이 '14 2951', '14리2951', '142 2951 -' 처럼 (2~3자리)(띄어쓰기·기호)(4자리) 뿐일 때.
     * 계기판·부품 번호와 헷갈리지 않게 그 줄에 다른 숫자·글자가 거의 없어야 함
     */
    fun plateDigits(text: String): Pair<String, String>? {
        if (DASH.containsMatchIn(text)) return null
        // 가운데는 띄어쓰기·기호, 또는 잘못 읽힌 글자 1~2개 ('러'를 '리'·'Ef'로 읽는 등)
        // 앞에 차 로고 글자가 같은 줄로 붙어 읽히기도 함 (KIA 로고 → 'KIN 144 2951')
        val re = Regex("^(?:[A-Za-z]{2,6}\\s+)?[^0-9A-Za-z가-힣]{0,3}(\\d{2,3})(?:\\s+|\\s*[^0-9\\s]{1,2}\\s*)(\\d{4})[^0-9A-Za-z가-힣]{0,3}$")
        // 앞 세 자리는 1~6으로 시작 ('010-5515-' 같은 끊긴 전화번호를 번호판으로 보지 않게)
        return text.lines().firstNotNullOfOrNull { l -> re.find(l.trim())?.takeIf { okFront(it.groupValues[1]) }?.let { it.groupValues[1] to it.groupValues[2] } }
    }

    /**
     * 번호판 숫자가 붙어서 읽힘: 한 줄이 '142951', 'KIA) 142951-' 처럼 6~7자리 숫자 한 덩어리뿐일 때 (뒤 4자리 + 앞 2~3자리).
     * 계기판 글자(km·ODO …)가 있으면 아님. 이것만으로는 번호판을 채우지 않음 (전용 인식기가 확인해야 함)
     */
    fun gluedPlate(text: String): Pair<String, String>? {
        if (DASH.containsMatchIn(text)) return null
        val re = Regex("^(?:[A-Za-z]{2,6}[^0-9A-Za-z가-힣\\s]{0,2}\\s*)?[^0-9A-Za-z가-힣]{0,3}(\\d{6,7})[^0-9A-Za-z가-힣]{0,3}$")
        return text.lines().firstNotNullOfOrNull { l -> re.find(l.trim())?.groupValues?.get(1)?.let { it.dropLast(4) to it.takeLast(4) }?.takeIf { okFront(it.first) } }
    }

    /** 번호판 앞자리: 두 자리, 또는 세 자리면 0으로 시작하지 않음 (010·011 … 전화번호 앞자리 빼기) */
    private fun okFront(f: String) = f.length == 2 || (f.length == 3 && f[0] != '0')

    /** 바깥 온도 표시 */
    private val TEMP = Regex("(?<![0-9])-?\\d{1,2}(?:\\.\\d)?\\s*(?:°|º|˚|o|O)?\\s*(?:[cC]|℃)(?![A-Za-z])")

    /** 휴대폰 번호: 글자 인식이 헷갈리는 글자(O→0, l→1, S→5 …)를 고치고, 띄어쓰기·하이픈 무시하고 찾음 */
    fun findPhone(text: String): String? {
        // 숫자 옆에 붙은 O·I·l 만 0·1로 고침 (그 밖의 글자는 그대로 → 엉뚱한 번호를 만들지 않음)
        fun fix(t: String) = t.replace(Regex("(?<=[0-9\\s-])[Oo](?=[0-9\\s-])|^[Oo](?=[0-9])"), "0")
            .replace(Regex("(?<=[0-9\\s-])[Il|](?=[0-9\\s-])"), "1")
        val re = Regex("01[016789]\\d{7,8}")
        val found = ArrayList<String>()
        for (line in text.lines()) {
            // 숫자 사이의 띄어쓰기·하이픈·점은 무시 (한 줄 안에서만)
            val compact = fix(line).replace(Regex("(?<=[0-9])[\\s\\-.·]+(?=[0-9])"), "")
            re.findAll(compact).forEach { m ->
                val d = m.value
                // 진짜 숫자가 충분히 있어야 함 (사진 속 무늬를 번호로 읽지 않게)
                if (line.count(Char::isDigit) < 9) return@forEach
                // 010-XXXX-XXXX: 11자리, 가운데 첫 숫자는 2~9
                val ok = if (d.startsWith("010")) d.length == 11 && d[3] in '2'..'9' else d.length in 10..11 && d[3] != '0'
                if (ok) found.add(d)
            }
        }
        return found.firstOrNull { it.startsWith("010") } ?: found.firstOrNull()
    }

    /** 계기판 주행거리: 'km'·'ODO' 가 보이는 사진에서만 (정비 사진 속 부품 번호를 잘못 읽지 않게) */
    fun odometer(text: String): String? = odo(text)?.first

    /** (주행거리, km 바로 옆에서 읽었는지) */
    private fun odo(text0: String): Pair<String, Boolean>? {
        // 바깥 온도(10°C, -5℃, '10 °c', '10 c')는 먼저 지움 → 주행거리 숫자에 붙어 읽히지 않게
        val text = text0.replace(TEMP, " ")
        // 계기판 숫자 글꼴(7세그먼트)은 글자로 잘못 읽히기 쉬움: B→8, S·$→5, O·D→0, Z→2, A→4, T→7 …
        fun fix(t: String) = t.map { c -> when (c) {
            'O', 'o', 'D', 'Q', '〇' -> '0'; 'I', 'l', '|', '!', 'i' -> '1'; 'Z', 'z' -> '2'
            'A', 'Y' -> '4'; 'S', 's', '$' -> '5'; 'G', 'b' -> '6'; 'T' -> '7'; 'B' -> '8'; 'g', 'q' -> '9'
            else -> c } }.joinToString("")
        // 숫자가 섞인 낱말만 고침 ('ZGIO' 같은 상자 글씨를 '2610'으로 만들지 않게): 숫자가 2개 이상이고 절반 이상
        fun fixWords(t: String) = Regex("[^\\s,]+").replace(t) { m ->
            val w = m.value; val d = w.count(Char::isDigit)
            if (d >= 2 && d * 2 >= w.count { it.isLetterOrDigit() }) fix(w) else w
        }
        val unit = Regex("\\s*(?:km|KM|Km|kM|㎞)")
        val cands = ArrayList<Long>()
        // 주행가능거리(남은 연료로 갈 수 있는 거리, 예: '주행가능거리 671 km')는 총 주행거리가 아님 → 뺌
        val range = Regex("가능|잔여|남은|DTE|RANGE|Range|range")
        val lines = text.lines()
        for ((idx, src) in (lines + text.replace("\n", " ")).withIndex()) {
            val prev = if (idx in 1 until lines.size) lines[idx - 1] else ""
            // 'km' 앞의 숫자 (띄어 읽힌 숫자 87 472 도 붙여서). 소수점 있는 건 구간거리(55.3 km)라 뺌
            val line = src.replace(Regex("[Kk][Mm]|㎞"), "km") // km 글자는 고치지 않게 먼저 표시
            val fixed = fixWords(line.replace("km", " \u0000")).replace(" \u0000", "km")
            // km 바로 앞 숫자 하나만: 붙은 숫자(156564) 또는 세 자리씩 띄어·쉼표로 끊긴 숫자(87 472, 156,564)
            //  → '10 156564' 처럼 앞의 다른 숫자(온도 등)는 붙이지 않음
            Regex("(?<![0-9])(\\d{1,3}(?:[ ,]\\d{3})+(?![0-9])|\\d+(?:\\.\\d+)?)").findAll(fixed).forEach { m ->
                val after = fixed.substring(m.range.last + 1)
                if (!unit.matchesAt(after, 0) && !after.trimStart().startsWith("km")) return@forEach
                // km/h(속도계), km/L(연비)는 주행거리 단위가 아님
                if (after.trimStart().drop(2).trimStart().startsWith("/")) return@forEach
                // 속도계 눈금이 붙어 읽힌 것 ('100 120 km/h' → 100120) 은 뺌
                if (scaleJoin(m.value)) return@forEach
                val raw = m.value.replace(" ", "")
                if (Regex("\\.\\d{1,2}$").containsMatchIn(raw)) return@forEach
                // 바로 앞 글(같은 줄 앞 14자, 또는 윗줄)이 '주행가능거리'면 남은 거리라 뺌
                val ctx = line.substring(maxOf(0, m.range.first - 14), m.range.first)
                if (range.containsMatchIn(ctx) || (line.substring(0, m.range.first).isBlank() && range.containsMatchIn(prev))) return@forEach
                raw.filter(Char::isDigit).toLongOrNull()?.takeIf { it in 1..2_000_000 }?.let { cands.add(it) }
            }
        }
        // 규칙(사장님 확인 2026-12-17): 'km' 바로 앞 숫자만, 1,000 미만은 무시
        cands.filter { it >= 1000 }.maxOrNull()?.let { return it.toString() to true }
        // 'ODO' 바로 옆 숫자 (km 를 m 로 읽거나 km 를 못 읽음, 2026-12-21 '59352m ODO') → 확인 필요(노란색)
        odoLabel(text)?.let { return it to false }
        // 7세그먼트 숫자 사이가 벌어져 두 덩어리로 읽히고 km 가 m 로 읽힘 (2026-12-24 실제: 126676km → 'I266 75m')
        //  → 'm'/'km' 바로 앞 숫자와 그 앞 덩어리를 붙여 5~7자리면 확인 필요(노란색)로 넣음
        splitUnit(lines.map(::fixWords))?.let { return it to false }
        // km 앞 숫자가 없음: 'km' 표시가 없는 계기판(SM5 임프레션 등, 2026-12-19)이면 따로 떨어진 큰 숫자를 확인 필요로 넣음
        return bareOdo(text, cue = text0)?.let { it to false }
    }

    private val SPLIT_UNIT = Regex("(?<![0-9A-Za-z.:,/])(\\d{1,6}) (\\d{1,6})\\s*(?:km|m)(?![A-Za-z/])", RegexOption.IGNORE_CASE)

    /** 'm'·'km' 앞에 두 덩어리로 끊겨 읽힌 주행거리 ('1266 75m' → 126675). 붙여서 5~7자리일 때만, 속도계 눈금·주행가능거리·TRIP 줄은 뺌 */
    private fun splitUnit(lines: List<String>): String? {
        val skip = Regex("(?i)가능|잔여|남은|DTE|RANGE|TRIP|구간")
        return lines.filterNot { skip.containsMatchIn(it) }.flatMap { line ->
            SPLIT_UNIT.findAll(line).mapNotNull { m ->
                val v = m.groupValues[1] + m.groupValues[2]
                if (v.length !in 5..7 || v.startsWith("0") || scaleJoin(m.groupValues[1] + " " + m.groupValues[2])) null else v.toLongOrNull()
            }.toList()
        }.filter { it in 10_000..2_000_000 }.maxOrNull()?.toString()
    }

    /** 띄어 읽힌 숫자가 속도계 눈금들이 붙은 것인지 ('120 140' → 120140 이 되면 안 됨): 모든 덩어리가 10의 배수이고 300 이하 */
    private fun scaleJoin(v: String): Boolean {
        val parts = v.split(' ', ',').filter { it.isNotEmpty() }
        return parts.size >= 2 && parts.all { p -> p.toIntOrNull()?.let { it in 0..300 && it % 10 == 0 } == true }
    }

    /** 'ODO' 글자 바로 앞·뒤의 4~7자리 숫자 (뒤에 붙은 m·km 허용). 소수점·영어에 붙은 숫자(P4397)는 아님 */
    private fun odoLabel(text: String): String? {
        val n = "(?<![0-9A-Za-z.,])(\\d{4,7})(?![0-9.,])"
        val re = Regex("(?i)ODO\\s*:?\\s*$n|$n\\s*(?:k?m)?\\s+ODO\\b")
        val skip = Regex("(?i)가능|잔여|남은|DTE|RANGE|TRIP|구간")
        return re.findAll(text).mapNotNull { m ->
            val g = m.groups[1] ?: m.groups[2] ?: return@mapNotNull null
            // 그 숫자가 있는 줄(과 숫자만 있는 줄이면 윗줄)이 주행가능거리·구간거리면 뺌
            val start = text.lastIndexOf('\n', g.range.first - 1) + 1
            val end = text.indexOf('\n', g.range.last).let { if (it < 0) text.length else it }
            val line = text.substring(start, end)
            val prev = if (start > 0) text.substring(text.lastIndexOf('\n', start - 2) + 1, start - 1) else ""
            // 숫자 바로 앞(사이에 다른 숫자 없이)에 '주행가능거리'·'TRIP' 이 있으면 그 값 ('TRIPA P4397 59352m' 의 59352 는 아님)
            val before = line.substring(0, g.range.first - start)
            val label = skip.findAll(before).lastOrNull()
            if ((label != null && before.substring(label.range.last + 1).none(Char::isDigit)) ||
                (before.isBlank() && skip.containsMatchIn(prev))) null
            else g.value.toLongOrNull()
        }.filter { it in 1000..2_000_000 }.maxOrNull()?.toString()
    }

    /** 속도계 눈금 숫자 (20, 40 … 260) */
    private val SPEED_SCALE = (20..260 step 20).map(Int::toString).toSet()

    /** 계기판이 분명한 글자: km·ODO·TRIP·rpm·연비·온도(℃) 또는 속도계 눈금 3개 이상 */
    private fun dashCue(text: String): Boolean {
        if (DASH.containsMatchIn(text) || Regex("연비|℃|°\\s*[cC]|구간|적산").containsMatchIn(text)) return true
        return Regex("(?<![0-9.])\\d{2,3}(?![0-9.])").findAll(text).map { it.value }.filter { it in SPEED_SCALE }.toSet().size >= 3
    }

    /**
     * 'km' 표시 없는 총 주행거리: 계기판 글자가 함께 보일 때만, 따로 떨어진 4~7자리 숫자(또는 세 자리씩 띄어진 숫자) 중 가장 큰 것.
     * 소수점·시계(12:30)·영어 글자에 붙은 숫자(x1000)·구간거리(TRIP)·주행가능거리 줄의 숫자는 뺌.
     * 영어 글자를 숫자로 바꾸지 않음 (상자 글씨를 숫자로 만들지 않게)
     */
    private fun bareOdo(text: String, cue: String): String? {
        if (!dashCue(cue)) return null  // 온도(℃)는 지우기 전 글자로 봄
        val range = Regex("가능|잔여|남은|DTE|RANGE|Range|range")
        val trip = Regex("(?i)TRIP|구간")
        val num = Regex("(?<![0-9A-Za-z.:,/])(\\d{1,3}(?: \\d{3})+|\\d{1,3}(?:,\\d{3})+|\\d{4,7})(?![0-9A-Za-z.:,/])")
        val lines = text.lines()
        val cands = ArrayList<Long>()
        for ((i, line) in lines.withIndex()) {
            if (range.containsMatchIn(line) || trip.containsMatchIn(line)) continue
            // 숫자만 있는 줄인데 윗줄이 '주행가능거리'·'TRIP' 이면 그 값이라 뺌
            val prev = lines.getOrNull(i - 1) ?: ""
            if (line.none { it.isLetter() } && (range.containsMatchIn(prev) || Regex("(?i)^\\s*TRIP\\s*[AB]?\\s*$").matches(prev))) continue
            num.findAll(line).filterNot { scaleJoin(it.value) }.forEach { m -> m.value.filter(Char::isDigit).toLongOrNull()?.takeIf { it in 1000..2_000_000 }?.let(cands::add) }
        }
        return cands.maxOrNull()?.toString()
    }


    /**
     * 번호판 전용 인식기 결과를 받아 줄지: 번호판 모양이고, 뒤 4자리가 일반 글자 읽기(OCR)에도 있어야 함
     * (모델이 엉뚱한 곳을 번호판으로 읽어도 걸러짐)
     */
    fun acceptModel(model: String, ocrText: String): String? {
        val p = Plates.normalize(model)
        if (!Plates.isPlate(p)) return null
        if (p.dropLast(4).lastOrNull()?.let { it in PLATE_HANGUL } != true) return null
        val digits = ocrText.filter(Char::isDigit)
        return p.takeIf { digits.contains(p.takeLast(4)) }
    }

    enum class Kind { PLATE, DASH, PHONE, NONE }

    /** 사진 종류: 번호판(일부라도) / 계기판 / 전화번호 / 그 밖 */
    fun kind(s: Shot) = when {
        s.plate != null || s.plateLike -> Kind.PLATE
        s.phone != null -> Kind.PHONE
        s.km != null || s.dashboard -> Kind.DASH
        else -> Kind.NONE
    }

    /**
     * 셔터 누르기 직전 비추는 동안 읽은 화면들(frames)로 찍은 사진(photo)의 빈칸을 채움.
     *  - 사진 종류는 사진 자체로 정함. 사진이 아무것도 못 읽었으면(로고만 등) 화면들에서 2번 이상 나온 종류
     *  - 그 종류의 값만 채움 (번호판 사진에 주행거리가 들어가는 일 없게)
     *  - 사진이 읽은 값은 절대 바꾸지 않음. 빈칸만, 화면 2장 이상에서 똑같이 읽힌 값으로
     */
    fun merge(photo: Shot, frames: List<Shot>): Shot {
        val k = kind(photo).takeIf { it != Kind.NONE }
            ?: frames.map(::kind).filter { it != Kind.NONE }.groupingBy { it }.eachCount()
                .maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key
            ?: return photo
        val same = frames.filter { kind(it) == k }
        fun <T> vote(xs: List<T?>): T? = xs.filterNotNull().groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key
        return when (k) {
            // 사진이 지역명 없이 읽었는데 화면들이 같은 번호에 지역명까지 읽었으면 붙임 (대구 80배5855)
            Kind.PLATE -> if (photo.plate != null) vote(same.map { it.plate })?.takeIf { p ->
                Plates.hasRegion(p) && !Plates.hasRegion(photo.plate) && p.endsWith(photo.plate) }?.let { p ->
                Shot(plate = p, phone = photo.phone, km = null, dashboard = false, partialPlate = false) } ?: photo
            else vote(same.map { it.plate })?.let { p ->
                Shot(plate = p, phone = null, km = null, dashboard = false, partialPlate = false) } ?: photo
            Kind.PHONE -> if (photo.phone != null) photo else vote(same.map { it.phone })?.let { ph ->
                Shot(plate = null, phone = ph, km = null, dashboard = false, partialPlate = false) } ?: photo
            Kind.DASH -> if (photo.km != null) photo else vote(same.map { it.km })?.let { km ->
                // km 표시 없이 읽은 값이면 확인 표시(노란색) 그대로
                Shot(plate = null, phone = null, km = km, kmSure = same.any { it.km == km && it.kmSure }, dashboard = false, partialPlate = false) } ?: photo
            Kind.NONE -> photo
        }
    }
}
