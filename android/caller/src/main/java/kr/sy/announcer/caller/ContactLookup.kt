package kr.sy.announcer.caller

import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Phone

/**
 * 휴대폰 연락처에서 차번호로 고객 번호 찾기.
 * 연락처 이름(또는 메모처럼 쓰는 회사/별명 칸이 아닌 '이름')에 차번호가 들어 있으면 찾음.
 *  1순위: 차번호 전체 (예: 83머4472, 지역명 포함 번호판도 OK)
 *  2순위: 한글+뒤 4자리 (예: 머4472) — 이름에 앞자리를 빼고 저장한 경우
 * 휴대폰 번호(010 등)를 우선으로 고름.
 */
object ContactLookup {
    private val PLATE = Regex("^(?:[가-힣]{2})?(\\d{2,3})([가-힣])(\\d{4})$")

    fun find(ctx: Context, plate: String): String? {
        val m = PLATE.matchEntire(plate) ?: return null
        val full = "${m.groupValues[1]}${m.groupValues[2]}${m.groupValues[3]}"
        val short = "${m.groupValues[2]}${m.groupValues[3]}"
        var best: String? = null
        var bestScore = 0
        ctx.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = (c.getString(0) ?: "").replace(Regex("\\s"), "")
                val num = (c.getString(1) ?: "").filter(Char::isDigit)
                if (num.length !in 9..11) continue
                var score = when {
                    name.contains(full) -> 10
                    name.contains(short) -> 5
                    else -> 0
                }
                if (score == 0) continue
                if (num.startsWith("01")) score += 2
                if (c.getInt(2) == Phone.TYPE_MOBILE) score += 1
                if (score > bestScore) { bestScore = score; best = num }
            }
        }
        return best
    }
}
