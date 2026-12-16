package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 입고 자동화가 휴대폰에 하는 일 (화면 읽기·뒤로·손가락 톡·카호스 열기·시간).
 * 실제로는 접근성 서비스로 하고, 테스트에서는 가짜 카호스 화면(src/test)으로 바꿔 끼움.
 */
interface Device {
    fun root(): AccessibilityNodeInfo?
    fun back()
    fun tap(x: Float, y: Float, ms: Long)
    /** 카호스 열기. 못 열면 false */
    fun launch(pkg: String, launcher: String?): Boolean
    fun clip(text: String)
    fun now(): Long = System.currentTimeMillis()
    fun sleep(ms: Long) = Thread.sleep(ms)
}

class SvcDevice(private val svc: AccessibilityService) : Device {
    override fun root(): AccessibilityNodeInfo? = try { svc.rootInActiveWindow } catch (_: Exception) { null }

    override fun back() { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }

    override fun tap(x: Float, y: Float, ms: Long) {
        val p = Path().apply { moveTo(x, y) }
        svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null)
    }

    override fun launch(pkg: String, launcher: String?): Boolean {
        val i = svc.packageManager.getLaunchIntentForPackage(pkg)
            ?: launcher?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(pkg, it) }
            ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try { svc.startActivity(i); true } catch (_: Exception) { false }
    }

    override fun clip(text: String) {
        val cm = svc.getSystemService(android.content.ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText("sy", text))
    }
}
