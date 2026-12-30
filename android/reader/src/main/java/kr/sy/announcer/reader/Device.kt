package kr.sy.announcer.reader

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 입고 자동화가 휴대폰에 하는 일 (화면 읽기·터치·시간).
 * 실제로는 접근성 서비스로 하고, 테스트에서는 가짜 카호스 화면(src/test)으로 바꿔 끼움.
 */
interface Device {
    fun root(): AccessibilityNodeInfo?
    fun clip(text: String)
    fun now(): Long = SystemClock.elapsedRealtime()
    fun sleep(ms: Long) = Thread.sleep(ms)
}

class SvcDevice(private val svc: AccessibilityService) : Device {
    override fun root(): AccessibilityNodeInfo? = try { svc.rootInActiveWindow } catch (_: Exception) { null }

    override fun clip(text: String) {
        val cm = svc.getSystemService(android.content.ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText("sy", text))
    }
}
