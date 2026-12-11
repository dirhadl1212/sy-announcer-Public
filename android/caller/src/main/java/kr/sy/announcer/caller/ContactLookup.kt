package kr.sy.announcer.caller

import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Phone

/**
 * 휴대폰 연락처에서 차량으로 고객 번호 찾기.
 *  1순위: 사장님 저장 방식 이름 (예: K3 0474, 스파크1883 — 카호스 화면의 차 이름으로 만든 것)
 *         또는 차번호 전체 (예: 83머4472)
 *  2순위: 한글+뒤 4자리 (예: 머4472)
 *  3순위: 카호스 고객 이름(예: 김지은)과 똑같은 이름의 연락처가 딱 한 명일 때
 *  4순위: 뒤 4자리만 맞는 연락처가 딱 하나일 때 (표시만, 카호스 등록은 안 함)
 * 휴대폰 번호(010 등)를 우선으로 고름.
 */
object ContactLookup {
    private val PLATE = Regex("^(?:[가-힣]{2})?(\\d{2,3})([가-힣])(\\d{4})$")

    fun find(ctx: Context, plate: String, snippet: String = ""): String? = findDetailed(ctx, plate, snippet)?.phone

    /** strong = 연락처 이름이 차 이름+뒤4자리(K3 0474) 또는 차번호 전체와 맞음 */
    data class Hit(val phone: String, val strong: Boolean, val name: String)

    private val CUSTOMER = Regex("\\n#고객:(.+)$")

    fun findDetailed(ctx: Context, plate: String, info: String = ""): Hit? {
        val customer = CUSTOMER.find(info)?.groupValues?.get(1)?.trim().orEmpty()
        val snippet = info.replace(CUSTOMER, "")
        // 차 이름으로 확실히 맞으면 그것, 아니면 카호스 고객 이름, 그것도 없으면 뒤 4자리만 맞은 것
        val car = byCar(ctx, plate, snippet)
        if (car?.strong == true) return car
        return byName(ctx, customer) ?: car
    }

    /**
     * 카호스 고객 이름(예: 김지은)과 연락처 이름이 똑같은 사람이 딱 한 명일 때 그 휴대폰 번호.
     * 같은 이름이 여럿이거나 휴대폰 번호가 여러 개면 엉뚱한 사람일 수 있어 쓰지 않음.
     */
    private fun byName(ctx: Context, customer: String): Hit? {
        val want = customer.replace(Regex("\\s"), "")
        if (want.length < 2) return null
        val nums = LinkedHashSet<String>()
        var raw = ""
        ctx.contentResolver.query(
            Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val n = (c.getString(0) ?: "").trim()
                if (n.replace(Regex("\\s"), "") != want) continue
                val num = (c.getString(1) ?: "").filter(Char::isDigit)
                if (num.length in 10..11 && num.startsWith("01")) { nums.add(num); raw = n }
            }
        }
        return if (nums.size == 1) Hit(nums.first(), true, raw) else null
    }

    private fun byCar(ctx: Context, plate: String, snippet: String): Hit? {
        val m = PLATE.matchEntire(plate) ?: return null
        val full = "${m.groupValues[1]}${m.groupValues[2]}${m.groupValues[3]}"
        val short = "${m.groupValues[2]}${m.groupValues[3]}"
        val last4 = m.groupValues[3]
        val named = CarName.contactName(snippet, plate)?.replace(" ", "")?.lowercase()
        var best: String? = null
        var bestName = ""
        var bestScore = 0
        val only4 = HashSet<String>()
        ctx.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val raw = (c.getString(0) ?: "").trim()
                val name = raw.replace(Regex("\\s"), "").lowercase()
                val num = (c.getString(1) ?: "").filter(Char::isDigit)
                if (num.length !in 9..11) continue
                var score = when {
                    named != null && name.contains(named) -> 10
                    name.contains(full) -> 10
                    name.contains(short) -> 5
                    Regex("(?<!\\d)$last4(?!\\d)").containsMatchIn(name) -> { only4.add(num); 1 }
                    else -> 0
                }
                if (score == 0) continue
                if (num.startsWith("01")) score += 2
                if (c.getInt(2) == Phone.TYPE_MOBILE) score += 1
                if (score > bestScore) { bestScore = score; best = num; bestName = raw }
            }
        }
        // 뒤 4자리만 맞으면 그런 연락처가 하나뿐일 때만 (다른 고객에게 걸지 않게)
        if (bestScore < 5 && only4.size != 1) return null
        return best?.let { Hit(it, bestScore >= 10, bestName) }
    }
}
