package kr.sy.announcer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * 업데이트하면 안드로이드가 '차번호 자동인식'(접근성)을 꺼 버림.
 *  → "눌러서 다시 켜기" 알림을 띄움 (스스로 켜는 권한은 보안 검사가 악성앱으로 의심해서 쓰지 않음)
 */
object AccessKeeper {
    private const val CH = "access"

    private fun component(ctx: Context) = ComponentName(ctx, PlateService::class.java).flattenToString()

    fun isOn(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.startsWith("${ctx.packageName}/") }
    }

    fun canSelfEnable(ctx: Context) = false

    fun trySelfEnable(ctx: Context): Boolean = isOn(ctx)

    /** 업데이트·재부팅 직후: 다시 켜거나, 못 켜면 알림 */
    fun ensure(ctx: Context) {
        if (trySelfEnable(ctx)) { cancel(ctx); return }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "차번호 자동인식", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(ctx, 7, settingsIntent(ctx),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(7, Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("차번호 자동인식이 꺼졌습니다")
            .setContentText("눌러서 '안내방송'을 다시 켜 주세요 (업데이트하면 안드로이드가 끔)")
            .setContentIntent(pi).setAutoCancel(true).build())
    }

    fun cancel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(7)

    /** 가능하면 이 앱의 접근성 화면으로 바로, 안 되면 접근성 목록 */
    fun settingsIntent(ctx: Context): Intent {
        val detail = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, component(ctx))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (detail.resolveActivity(ctx.packageManager) != null) detail
        else Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
