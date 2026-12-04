package kr.sy.announcer

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 카호스 앱 화면에서 차번호를 읽고 플로팅 창을 띄우는 서비스.
 * (안드로이드 "접근성" 권한으로 동작)
 */
class PlateService : AccessibilityService() {

    data class Detect(val plate: String?, val candidates: List<String>, val source: String)

    companion object {
        @Volatile var connected = false
        private val IGNORE = setOf("com.android.systemui", "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin")
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var overlay: Overlay? = null
    private var pending = false

    private var auto = Detect(null, emptyList(), "none")
    private var heldPlate: String? = null
    private var manualPlate: String? = null
    var lockUntil = 0L

    val currentPlate: String? get() = manualPlate ?: auto.plate ?: heldPlate

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = true
        prefs = Prefs(this)
        overlay = Overlay(this, prefs)
        AnnounceService.start(this)
        scan()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (pending) return
        pending = true
        handler.postDelayed({ pending = false; scan() }, 300)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        connected = false
        overlay?.remove()
        overlay = null
        super.onDestroy()
    }

    fun chooseManual(p: String) {
        manualPlate = p
        render()
    }

    fun backToAuto() {
        manualPlate = null
        render()
    }

    private fun scan() {
        val ov = overlay ?: return
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg in IGNORE) return
        if (pkg == packageName) { ov.hide(); return }

        val all = LinkedHashSet<String>()
        val sel = LinkedHashSet<String>()
        walk(root, false, all, sel, intArrayOf(0), 0)

        if (all.isNotEmpty() && prefs.targetPkg != pkg) {
            // 차번호가 처음 보인 앱(카호스)을 기억해 그 앱에서만 창을 띄움
            if (prefs.targetPkg == null || prefs.allApps) prefs.targetPkg = pkg
        }
        val show = prefs.allApps || pkg == prefs.targetPkg || all.isNotEmpty()
        if (!show) { ov.hide(); return }
        ov.show()

        if (System.currentTimeMillis() < lockUntil || Status.speaking) { render(); return }

        val next = when {
            sel.size == 1 -> Detect(sel.first(), if (all.size > 1) all.take(12) else emptyList(), "selected")
            all.size == 1 -> Detect(all.first(), emptyList(), "single")
            all.isEmpty() -> Detect(null, emptyList(), "none")
            else -> Detect(null, all.take(12), "many")
        }
        if (next != auto) {
            // 카호스에서 "다른 차량"을 새로 골랐을 때만 바뀜. 잠깐 안 보이는 정도로는 유지
            if (next.plate != null && next.plate != heldPlate) {
                heldPlate = next.plate
                manualPlate = null
            }
            auto = next
        }
        render()
    }

    private fun walk(
        n: AccessibilityNodeInfo, inSel: Boolean,
        all: MutableSet<String>, sel: MutableSet<String>, count: IntArray, depth: Int
    ) {
        if (count[0]++ > 4000 || depth > 80) return
        if (!n.isVisibleToUser) return
        val s = inSel || n.isSelected || n.isChecked
        val texts = listOfNotNull(n.text, n.contentDescription)
        for (t in texts) {
            val ps = Plates.find(t)
            all.addAll(ps)
            if (s) sel.addAll(ps)
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            walk(c, s, all, sel, count, depth + 1)
        }
    }

    private fun render() {
        val p = currentPlate
        val src = when {
            manualPlate != null -> "직접 고른 번호입니다."
            auto.plate == null && heldPlate != null -> "마지막으로 선택한 차량을 유지하고 있습니다."
            auto.source == "selected" -> "선택된 차량에서 자동 인식"
            auto.source == "single" -> "화면에서 자동 인식"
            auto.source == "many" -> "차량이 여러 대 보입니다. 방송할 차량을 누르세요."
            else -> "화면에서 차번호를 찾지 못했습니다."
        }
        overlay?.update(p, src, auto.candidates, manualPlate != null)
    }

    /** 플로팅 창 버튼에서 호출 */
    fun announce(kind: String) {
        val p = currentPlate
        if (p == null) {
            Status.post("차번호가 없습니다. 카호스에서 차량을 선택하세요.", false)
            return
        }
        lockUntil = System.currentTimeMillis() + 3000
        if (prefs.forward) Remote.send(this, kind, p)
        else {
            AnnounceService.start(this)
            Announcer.get(this).enqueue(kind, p, "이 기기")
        }
    }
}
