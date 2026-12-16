package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 화면에 보이는 글자를 순서대로 모아 성열카 매니저에 넘겨 주기만 하는 서비스.
 * 차번호 찾기·플로팅 창·방송은 모두 성열카 매니저가 함 → 이 앱은 거의 바꿀 일이 없음.
 */
class ReaderService : AccessibilityService() {
    companion object {
        private val SCREEN = Uri.parse("content://kr.sy.announcer.screen")
        private val IGNORE = setOf("com.android.systemui", "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private var lastSig = 0
    private var lastSent = 0L

    // 성열카 매니저 → '카호스 입고 해 줘' (같은 서명 앱만 보낼 수 있음)
    private val intakeRcv = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val pkg = i.getStringExtra("pkg").orEmpty()
            val plate = i.getStringExtra("plate").orEmpty()
            if (pkg.isEmpty() || (plate.isEmpty() && i.getStringExtra("phone").isNullOrEmpty() && i.getStringExtra("fallback").isNullOrEmpty())) return
            Intake(this@ReaderService, pkg, plate, i.getStringExtra("phone").orEmpty(), i.getStringExtra("km").orEmpty(), i.getStringExtra("launcher"), i.getStringExtra("fallback"), i.getBooleanExtra("update", false)) { msg ->
                tell("intake", msg, null)
            }.start()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val f = IntentFilter("kr.sy.announcer.reader.INTAKE")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(intakeRcv, f, "kr.sy.announcer.permission.CALL", null, Context.RECEIVER_EXPORTED)
        else registerReceiver(intakeRcv, f, "kr.sy.announcer.permission.CALL", null)
        tell("hello", "", null)
        dump()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (pending) return
        pending = true
        handler.postDelayed({ pending = false; dump() }, 300)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        try { unregisterReceiver(intakeRcv) } catch (_: Exception) {}
        tell("bye", "", null)
        super.onDestroy()
    }

    private fun dump() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg in IGNORE) return
        val texts = ArrayList<String>()
        val sel = ArrayList<Boolean>()
        walk(root, false, texts, sel, intArrayOf(0), 0)
        val sig = (pkg + texts.joinToString("\u0001") + sel.joinToString("")).hashCode()
        val now = System.currentTimeMillis()
        // 같은 화면이면 다시 보내지 않음 (단, 10초에 한 번은 살아 있다고 알림)
        if (sig == lastSig && now - lastSent < 10_000) return
        lastSig = sig; lastSent = now
        tell("screen", pkg, Bundle().apply {
            putStringArrayList("texts", texts)
            putBooleanArray("sel", sel.toBooleanArray())
        })
    }

    private fun walk(n: AccessibilityNodeInfo, inSel: Boolean, texts: MutableList<String>, sel: MutableList<Boolean>, count: IntArray, depth: Int) {
        if (count[0]++ > 4000 || depth > 80) return
        if (!n.isVisibleToUser) return
        val s = inSel || n.isSelected || n.isChecked
        for (t in listOfNotNull(n.text, n.contentDescription)) {
            if (t.isNotEmpty() && texts.size < 6000) { texts.add(t.toString().take(4000)); sel.add(s) }
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            walk(c, s, texts, sel, count, depth + 1)
        }
    }

    private fun tell(method: String, arg: String, extras: Bundle?) {
        try { contentResolver.call(SCREEN, method, arg, extras) } catch (_: Exception) {
            // 성열카 매니저가 아직 설치·실행 전이면 다음 화면 때 다시
            lastSig = 0
        }
    }
}
