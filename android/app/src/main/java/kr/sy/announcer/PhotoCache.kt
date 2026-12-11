package kr.sy.announcer

import org.json.JSONArray
import org.json.JSONObject

/**
 * 태블릿(중심 기기)이 보관하는 '차량별 정비 사진 목록'.
 * PC 크롬의 카호스 화면이 받아 온 목록을 확장 프로그램이 보내 줌 (로그인 없이).
 * 차번호·계기판 사진은 넣지 않음.
 */
object PhotoCache {
    private val NEVER = setOf("PLATE_NUMBER", "MILEAGE")
    private data class Entry(val plate: String, val mobile: String, val photos: JSONArray, val at: Long)
    private val map = LinkedHashMap<String, Entry>()

    fun put(orders: JSONArray) = synchronized(map) {
        for (i in 0 until orders.length()) {
            val o = orders.optJSONObject(i) ?: continue
            val plate = Plates.normalize(o.optString("plate"))
            if (plate.isBlank()) continue
            map.remove(plate)
            map[plate] = Entry(plate, o.optString("mobile").filter(Char::isDigit), clean(o.optJSONArray("photos")), System.currentTimeMillis())
        }
        while (map.size > 300) map.remove(map.keys.first())
    }

    /** {"plate","mobile","photos":[{url,type}]} 또는 null */
    fun get(plate: String): JSONObject? = synchronized(map) {
        val want = Plates.normalize(plate)
        val e = map[want] ?: map.values.lastOrNull { it.plate.takeLast(5) == want.takeLast(5) } ?: return null
        JSONObject().put("plate", e.plate).put("mobile", e.mobile).put("photos", e.photos)
    }

    fun clean(arr: JSONArray?): JSONArray {
        val out = JSONArray()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val url = p.optString("url")
            if (url.startsWith("https://") && p.optString("type") !in NEVER) out.put(JSONObject().put("url", url).put("type", p.optString("type")))
        }
        return out
    }
}
