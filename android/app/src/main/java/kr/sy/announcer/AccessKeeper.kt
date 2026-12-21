package kr.sy.announcer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * 차번호 인식은 따로 설치한 '성열카 차번호 인식' 앱(접근성)이 맡음.
 * 그 앱은 거의 업데이트하지 않으므로, 성열카 매니저를 업데이트해도 차번호 인식이 꺼지지 않음.
 * 여기서는 그 앱이 설치·켜져 있는지, '다른 앱 위에 표시'가 허용됐는지 확인하고 안내만 함.
 */
object AccessKeeper {
    private const val CH = "access"
    const val READER_PKG = PlateService.READER_PKG
    /** 차번호 인식 앱 최신 번호 (reader/build.gradle.kts의 versionCode와 같게) */
    const val READER_VERSION = 17L
    const val READER_URL = "https://github.com/dirhadl1212/sy-announcer-Public/releases/latest/download/sy-reader.apk"

    fun readerInstalled(ctx: Context) = readerCode(ctx) != null

    fun readerCode(ctx: Context): Long? = try {
        val pi = ctx.packageManager.getPackageInfo(READER_PKG, 0)
        @Suppress("DEPRECATION")
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    } catch (_: Exception) { null }

    /** 차번호 인식(접근성)이 켜져 있는지 */
    fun isOn(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.startsWith("$READER_PKG/") }
    }

    fun canSelfEnable(ctx: Context) = false
    fun trySelfEnable(ctx: Context): Boolean = isOn(ctx)

    /** 재부팅·업데이트 직후: 인식 앱이 꺼져 있으면 알림 */
    fun ensure(ctx: Context) {
        if (isOn(ctx)) { cancel(ctx); return }
        notify(ctx, 7, settingsIntent(ctx),
            if (readerInstalled(ctx)) "차번호 인식이 꺼져 있습니다" else "'성열카 차번호 인식' 앱을 설치하세요",
            if (readerInstalled(ctx)) "눌러서 '성열카 차번호 인식'을 켜 주세요 (한 번만 켜면 업데이트해도 유지)"
            else "성열카 매니저를 열어 '차번호 인식 앱 설치'를 누르세요")
    }

    /** 플로팅 창을 띄우려면 '다른 앱 위에 표시' 허용 필요 */
    fun ensureOverlay(ctx: Context) {
        if (Settings.canDrawOverlays(ctx)) return
        notify(ctx, 8, overlayIntent(ctx), "플로팅 창을 띄울 수 없습니다",
            "눌러서 '성열카 매니저'의 '다른 앱 위에 표시'를 허용해 주세요 (한 번만)")
    }

    private fun notify(ctx: Context, id: Int, intent: Intent, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "차번호 자동인식", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(ctx, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(id, Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true).build())
    }

    fun cancel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(7)

    /** 접근성 설정 화면 (삼성은 '앱 바로 열기'를 막아서 목록 화면으로) */
    fun settingsIntent(ctx: Context): Intent =
        if (readerInstalled(ctx)) Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        else Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun overlayIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
