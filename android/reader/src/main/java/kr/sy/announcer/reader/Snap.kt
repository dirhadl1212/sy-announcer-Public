package kr.sy.announcer.reader

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPOutputStream

/**
 * 카호스 화면 기록 (문제 해결용).
 * 화면의 버튼·글자·입력칸 구조를 JSON으로 저장해 성열카 매니저에 넘기면, 매니저가 휴대폰에 보관하고 GitHub(비공개)에 올림.
 * 같은 형식을 테스트(src/test)에서 읽어 가짜 카호스 화면으로 다시 만들어 입고 자동화를 미리 검증함.
 *
 * 칸 형식: c=종류, id=화면 id, t=글자, d=설명, h=안내 글, b=[왼,위,오른,아래], f=상태, n=안쪽 칸들
 *  f 글자: e=입력칸 k=누를 수 있음 s=스크롤 H=안내 글 보이는 중 S=선택됨 C=체크됨 F=입력 중
 */
object Snap {
    fun node(n: AccessibilityNodeInfo, depth: Int = 0, count: IntArray = intArrayOf(0)): JSONObject? {
        if (count[0]++ > 3000 || depth > 80) return null
        if (n.packageName?.toString() != CARHOS_PACKAGE || !n.isVisibleToUser || n.isPassword) return null
        val o = JSONObject()
        n.className?.toString()?.substringAfterLast('.')?.let { o.put("c", it) }
        n.viewIdResourceName?.let { o.put("id", it.substringAfter(":id/")) }
        n.text?.let { o.put("t", it.toString().take(2000)) }
        n.contentDescription?.let { o.put("d", it.toString().take(2000)) }
        if (android.os.Build.VERSION.SDK_INT >= 26) n.hintText?.let { o.put("h", it.toString()) }
        val b = Rect(); n.getBoundsInScreen(b)
        o.put("b", JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom))
        val f = StringBuilder()
        if (n.isEditable) f.append('e')
        if (n.isClickable) f.append('k')
        if (n.isScrollable) f.append('s')
        if (android.os.Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) f.append('H')
        if (n.isSelected) f.append('S')
        if (n.isChecked) f.append('C')
        if (n.isFocused) f.append('F')
        if (f.isNotEmpty()) o.put("f", f.toString())
        val kids = JSONArray()
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            node(c, depth + 1, count)?.let { kids.put(it) }
        }
        if (kids.length() > 0) o.put("n", kids)
        return o
    }

    fun screen(r: AccessibilityNodeInfo): JSONObject =
        JSONObject().put("pkg", r.packageName?.toString().orEmpty()).put("root", node(r) ?: JSONObject())

    /** 화면 모양 (같은 화면이면 같은 값). digitsOff=true 면 숫자를 지워 '다른 차의 같은 화면'도 같게 봄 */
    fun sig(r: AccessibilityNodeInfo, digitsOff: Boolean = false): Int {
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo, d: Int) {
            if (sb.length > 200_000 || d > 80 || n.packageName?.toString() != CARHOS_PACKAGE || !n.isVisibleToUser || n.isPassword) return
            sb.append(d).append(n.className).append('|')
            if (digitsOff) {
                // 숫자·차번호·이름처럼 차마다 바뀌는 글은 빼고, 버튼·칸 이름 같은 짧은 한글만 남김
                val t = (n.text ?: n.contentDescription)?.toString().orEmpty()
                if (!n.isEditable && t.length <= 12 && t.none { it.isDigit() }) sb.append(t)
            } else {
                sb.append(n.text).append('|').append(n.contentDescription).append('|').append(n.isEditable)
            }
            sb.append(';')
            for (i in 0 until n.childCount) (try { n.getChild(i) } catch (_: Exception) { null })?.let { walk(it, d + 1) }
        }
        walk(r, 0)
        return sb.toString().hashCode()
    }

    /** 칸 이름표 (기록·테스트에서 같은 칸을 같은 이름으로 부르려고) */
    fun label(n: AccessibilityNodeInfo): String {
        val t = n.text?.toString()?.trim().orEmpty()
        val d = n.contentDescription?.toString()?.trim().orEmpty()
        val h = if (android.os.Build.VERSION.SDK_INT >= 26) n.hintText?.toString()?.trim().orEmpty() else ""
        val id = n.viewIdResourceName?.substringAfter(":id/").orEmpty()
        return when {
            n.isEditable -> "입력칸(" + listOf(h, d, id).firstOrNull { it.isNotEmpty() }.orEmpty() + ")"
            t.isNotEmpty() -> t.take(40)
            d.isNotEmpty() -> d.take(40)
            id.isNotEmpty() -> "#$id"
            else -> n.className?.toString()?.substringAfterLast('.').orEmpty()
        }
    }

    fun gzip(s: String): ByteArray {
        val bo = ByteArrayOutputStream()
        GZIPOutputStream(bo).use { it.write(s.toByteArray(Charsets.UTF_8)) }
        return bo.toByteArray()
    }

    fun stamp(t: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.KOREA).format(Date(t))

    fun actionName(a: Int): String = when (a) {
        AccessibilityNodeInfo.ACTION_CLICK -> "click"
        AccessibilityNodeInfo.ACTION_SET_TEXT -> "settext"
        AccessibilityNodeInfo.ACTION_PASTE -> "paste"
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> "scrolldown"
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> "scrollup"
        AccessibilityNodeInfo.ACTION_FOCUS -> "focus"
        AccessibilityNodeInfo.ACTION_CLEAR_FOCUS -> "clearfocus"
        AccessibilityNodeInfo.ACTION_SET_SELECTION -> "select"
        else -> "a$a"
    }

    fun setTextArgs(b: Bundle?) = b?.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE)?.toString()
}

/**
 * 입고 한 번의 기록: 누르기·입력 하나 하기 직전의 화면과 그 동작을 차례로 모음.
 * 멈추면 이 기록을 매니저로 넘겨 저장·업로드 → 어디서 왜 멈췄는지 스크린샷 없이 알 수 있음.
 */
class Trace(private val input: JSONObject) {
    private val start = System.currentTimeMillis()
    private val screens = JSONArray()
    private val steps = JSONArray()
    private val says = JSONArray()
    private var lastSig = 0
    private var lastIdx = -1

    /** 지금 화면을 (바뀌었으면) 저장하고 그 번호 */
    @Synchronized fun screen(r: AccessibilityNodeInfo?): Int {
        if (r == null) return lastIdx
        val s = try { Snap.sig(r) } catch (_: Exception) { return lastIdx }
        if (s == lastSig && lastIdx >= 0) return lastIdx
        if (screens.length() >= 60) return lastIdx
        screens.put(try { Snap.screen(r) } catch (e: Exception) { JSONObject().put("error", e.toString()) })
        lastSig = s; lastIdx = screens.length() - 1
        return lastIdx
    }

    /** 칸에 한 동작 (누르기·글 넣기·스크롤 …) */
    /** idx: 동작 직전에 screen()으로 저장해 둔 화면 번호 (동작 뒤에 읽으면 이미 바뀐 화면이 읽힘) */
    @Synchronized fun act(idx: Int, n: AccessibilityNodeInfo, action: Int, args: Bundle?, ok: Boolean) {
        val b = android.graphics.Rect(); n.getBoundsInScreen(b)
        steps.put(JSONObject().put("ms", System.currentTimeMillis() - start).put("screen", idx)
            .put("act", Snap.actionName(action)).put("on", Snap.label(n))
            .put("at", JSONArray().put(b.centerX()).put(b.centerY()))
            .apply { Snap.setTextArgs(args)?.let { put("text", it) } }
            .put("ok", ok))
    }

    /** 칸이 아닌 동작 (뒤로 가기, 손가락 톡, 카호스 열기) */
    @Synchronized fun global(r: AccessibilityNodeInfo?, act: String, x: Float = -1f, y: Float = -1f) {
        val idx = screen(r)
        steps.put(JSONObject().put("ms", System.currentTimeMillis() - start).put("screen", idx).put("act", act)
            .apply { if (x >= 0) put("at", JSONArray().put(x.toInt()).put(y.toInt())) })
    }

    @Synchronized fun say(msg: String) { says.put(JSONObject().put("ms", System.currentTimeMillis() - start).put("msg", msg)) }

    @Synchronized fun json(r: AccessibilityNodeInfo?, result: String, message: String, version: Long): String {
        val last = screen(r)
        return JSONObject()
            .put("v", 1).put("kind", "intake").put("reader", version)
            .put("time", Snap.stamp(start)).put("input", input)
            .put("result", result).put("message", message).put("lastScreen", last)
            .put("say", says).put("steps", steps).put("screens", screens)
            .toString()
    }
}
