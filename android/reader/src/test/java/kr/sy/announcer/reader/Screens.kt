package kr.sy.announcer.reader

import org.json.JSONArray
import org.json.JSONObject

/** 테스트용 화면 만들기 (Snap 형식 JSON). 칸은 위에서 아래로 100씩 내려가며 놓임 */
class ScreenBuilder(private val name: String) {
    private val kids = JSONArray()
    private var y = 100

    private fun add(o: JSONObject, h: Int = 80): ScreenBuilder {
        o.put("b", JSONArray().put(40).put(y).put(1040).put(y + h)); y += h + 20
        kids.put(o); return this
    }
    fun text(t: String) = add(JSONObject().put("c", "TextView").put("t", t))
    fun button(t: String) = add(JSONObject().put("c", "Button").put("t", t).put("f", "k"))
    fun icon(desc: String) = add(JSONObject().put("c", "ImageButton").put("d", desc).put("f", "k"))
    /** 글자가 비어 안내 글이 보이는 입력칸이면 hint 만, 글이 들어 있으면 value */
    fun edit(hint: String? = null, value: String? = null) = add(JSONObject().put("c", "EditText").apply {
        if (hint != null) put("h", hint)
        if (value != null) { put("t", value); put("f", "ek") } else { if (hint != null) put("t", hint); put("f", "ekH") }
    })
    fun build(): JSONObject = JSONObject().put("name", name).put("pkg", CARHOS_PACKAGE).put("root",
        JSONObject().put("c", "FrameLayout").put("b", JSONArray().put(0).put(0).put(1080).put(2400))
            .put("n", JSONArray().put(JSONObject().put("c", "ScrollView").put("f", "s")
                .put("b", JSONArray().put(0).put(0).put(1080).put(2400)).put("n", kids))))
}

fun screen(name: String, f: ScreenBuilder.() -> Unit) = ScreenBuilder(name).apply(f).build()
