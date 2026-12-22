package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * 휴대폰에서 모은 실제 카호스 입고 기록(src/test/resources/traces 폴더의 .json 또는 .json.gz)을 다시 재생.
 *  - 기록의 "expect" 가 있으면 그 결과, 없으면 기록 당시 결과(result)와 같아야 함.
 *  - 멈춘 기록을 고쳤으면 "expect": "ok" 로 바꾸고, 고친 뒤 카호스가 보여 줄 화면 규칙을 "extraRules" 에 더함:
 *      {"from": 화면번호, "act": "click", "on": "버튼 글자", "to": 화면번호, "text": (글 넣기면 그 글)}
 * 고객 이름·전화번호는 tools/anonymize-trace.py 로 가린 뒤 넣을 것 (이 저장소는 공개).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TraceReplayTest {
    private val svc = object : AccessibilityService() {
        override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
        override fun onInterrupt() {}
    }

    private fun traces(): List<File> {
        val url = javaClass.classLoader!!.getResource("traces") ?: return emptyList()
        return File(url.toURI()).listFiles { f -> f.name.endsWith(".json") || f.name.endsWith(".json.gz") }?.sortedBy { it.name }.orEmpty()
    }

    private fun read(f: File): JSONObject = JSONObject(
        if (f.name.endsWith(".gz")) GZIPInputStream(f.inputStream()).bufferedReader().readText() else f.readText())

    @Test fun 기록_재생() {
        val fails = ArrayList<String>()
        for (f in traces()) {
            val t = read(f)
            if (t.optString("kind") != "intake") continue
            val fake = FakeCarhos.fromTrace(t)
            t.optJSONArray("extraRules")?.let { a ->
                for (i in 0 until a.length()) a.getJSONObject(i).let { r ->
                    fake.rules.add(0, FakeCarhos.Rule(if (r.has("from")) r.getInt("from") else null, r.getString("act"), r.optString("on"), r.getInt("to"), r.optString("text").ifEmpty { null }))
                }
            }
            val inp = t.getJSONObject("input")
            val says = ArrayList<String>()
            val intake = Intake(svc, fake.pkg, inp.optString("plate"), inp.optString("phone"), inp.optString("km"),
                inp.optString("launcher").ifEmpty { null }.takeIf { it != "null" } ?: "x.Main",
                inp.optString("fallback").ifEmpty { null }.takeIf { it != "null" }, inp.optBoolean("update"),
                report = { says.add(it) }, contacts = { _, _ -> inp.optString("contactPhone") })
            intake.dev = fake
            val want = t.optString("expect").ifEmpty { t.optString("result") }
            val got = intake.execute()
            if (got != want) fails.add("${f.name}: 기대 $want, 실제 $got\n  ${says.lastOrNull()}\n  " + fake.log.takeLast(25).joinToString("\n  "))
        }
        assertEquals(fails.joinToString("\n\n"), 0, fails.size)
    }
}
