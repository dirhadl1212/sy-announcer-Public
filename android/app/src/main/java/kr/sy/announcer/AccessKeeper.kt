package kr.sy.announcer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * 업데이트하면 안드로이드가 '차번호 자동인식'(접근성)을 꺼 버림.
 *  - PC에서 한 번 권한을 주면(pc-setup/휴대폰-자동켜기.bat) 업데이트 직후 앱이 스스로 다시 켬
 *  - 권한이 없으면 "눌러서 다시 켜기" 알림을 띄움
 */
object AccessKeeper {
    private const val CH = "access"

    private fun component(ctx: Context) = ComponentName(ctx, PlateService::class.java).flattenToString()

    fun isOn(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.startsWith("${ctx.packageName}/") }
    }

    fun canSelfEnable(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** 꺼져 있으면 스스로 켜기 (권한이 있을 때만). 켰으면 true */
    fun trySelfEnable(ctx: Context): Boolean {
        if (isOn(ctx)) return true
        if (!canSelfEnable(ctx)) return false
        return try {
            val cr = ctx.contentResolver
            val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val list = cur.split(':').filter { it.isNotBlank() && !it.startsWith("${ctx.packageName}/") } + component(ctx)
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        } catch (_: Exception) { false }
    }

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
