package kr.sy.announcer

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.io.File

/** 버전·내용·서명을 검증한 본체만 Android의 설치 관리자에 넘긴다. */
object UpdateInstall {
    private const val CHANNEL = "sy-release-confirm"
    private const val NOTICE = 4108
    private const val RESULT = "kr.sy.announcer.UPDATE_RESULT"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sy-install", Context.MODE_PRIVATE)

    fun allowed(ctx: Context): Boolean = try {
        ctx.packageManager.canRequestPackageInstalls()
    } catch (_: Exception) { false }

    private fun data(id: Int, code: Int) = Uri.parse("sy-manager://update/$id/$code")

    /** 작업 스레드에서만 호출한다. true는 설치 요청을 접수했다는 뜻이다. */
    fun start(ctx: Context, file: File, code: Int, automatic: Boolean): Boolean {
        if (code <= BuildConfig.VERSION_CODE || !file.isFile || !allowed(ctx)) return false
        val installer = ctx.packageManager.packageInstaller
        var id = -1
        var sent = false
        try {
            val length = file.length()
            if (length < 1 || Updates.busy(ctx, automatic)) return false
            val params = SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(ctx.packageName)
                setSize(length)
                if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
                if (Build.VERSION.SDK_INT >= 31) {
                    setRequireUserAction(if (automatic) SessionParams.USER_ACTION_NOT_REQUIRED
                        else SessionParams.USER_ACTION_REQUIRED)
                }
            }
            id = installer.createSession(params)
            installer.openSession(id).use { session ->
                file.inputStream().use { src ->
                    session.openWrite("base.apk", 0, length).use { sink ->
                        check(src.copyTo(sink, 65536) == length)
                        session.fsync(sink)
                    }
                }
                // 시스템이 결과와 승인 Intent를 채우므로 이 콜백만 mutable이다.
                val callback = Intent(ctx, UpdateResultReceiver::class.java)
                    .setAction(RESULT).setData(data(id, code))
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val result = PendingIntent.getBroadcast(ctx, id, callback, flags)
                if (!allowed(ctx) || Updates.busy(ctx, automatic)) return false
                check(prefs(ctx).edit().clear().putInt("id", id).putInt("code", code).commit())
                session.commit(result.intentSender)
                sent = true
            }
        } catch (_: Exception) {
            // 쓰기나 commit이 실패하면 아직 접수되지 않은 세션만 지운다.
        } finally {
            if (!sent && id >= 0) {
                runCatching { installer.abandonSession(id) }
                if (prefs(ctx).getInt("id", -1) == id) prefs(ctx).edit().clear().apply()
            }
        }
        return sent
    }

    /** OS의 명시적인 설치 확인 화면을 검증해 필요한 정보만 유지한다. */
    @Suppress("DEPRECATION")
    private fun approval(ctx: Context, intent: Intent, id: Int): Intent? {
        if (intent.getPackage() == null && intent.component == null) return null
        if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, id) != id) return null
        val resolved = ctx.packageManager.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY)
            ?.activityInfo ?: return null
        if (resolved.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) return null
        if (intent.action !in setOf("android.content.pm.action.CONFIRM_INSTALL",
                "android.content.pm.action.CONFIRM_PERMISSIONS")) return null
        val component = ComponentName(resolved.packageName, resolved.name)
        return Intent(intent.action).setComponent(component)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** 앱 내 승인 버튼에서도 알림과 동일한 시스템 화면을 연다. 프로세스 재시작도 지원한다. */
    fun confirm(activity: Activity, expectedCode: Int): Boolean {
        return try {
            val p = prefs(activity)
            val id = p.getInt("id", -1)
            val component = ComponentName.unflattenFromString(p.getString("component", null) ?: return false)
                ?: return false
            if (id < 0 || p.getInt("code", 0) != expectedCode || expectedCode <= BuildConfig.VERSION_CODE ||
                Updates.busy(activity, false)) return false
            val info = activity.packageManager.packageInstaller.getSessionInfo(id) ?: return false
            if (info.installerPackageName != activity.packageName || info.appPackageName != activity.packageName) return false
            val request = Intent(p.getString("action", null)).setComponent(component)
            activity.startActivity(approval(activity, request, id) ?: return false)
            true
        } catch (_: Exception) { false }
    }

    @Suppress("DEPRECATION")
    internal fun receive(ctx: Context, intent: Intent) {
        val p = prefs(ctx)
        val id = p.getInt("id", -1)
        val code = p.getInt("code", 0)
        if (id < 0 || code <= 0 || intent.action != RESULT || intent.data != data(id, code) ||
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != id ||
            !intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val target = runCatching {
                val request = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                request?.let { approval(ctx, it, id) }
            }.getOrNull()
            if (target == null) {
                runCatching { ctx.packageManager.packageInstaller.abandonSession(id) }
                p.edit().clear().apply()
                Updater.installResult(ctx, code, PackageInstaller.STATUS_FAILURE_INVALID)
                return
            }
            p.edit().putString("component", target.component!!.flattenToString())
                .putString("action", target.action).apply()
            Updater.installResult(ctx, code, status)
            runCatching {
                if (!nm.areNotificationsEnabled()) return@runCatching
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "업데이트 설치", NotificationManager.IMPORTANCE_DEFAULT))
                val pi = PendingIntent.getActivity(ctx, id, target,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                nm.notify(NOTICE, Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("성열카 매니저 업데이트")
                    .setContentText("누르면 Android 설치 승인 화면이 열립니다.")
                    .setContentIntent(pi).setAutoCancel(true).build())
            }
        } else {
            p.edit().clear().apply()
            runCatching { nm.cancel(NOTICE) }
            Updater.installResult(ctx, code, status)
        }
    }
}

class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        UpdateInstall.receive(context, intent)
    }
}

/** 자동 설치는 화면이 꺼지고 고객 작업과 방송이 모두 끝나야 한다. */
internal object Updates {
    fun canStart(automatic: Boolean, enabled: Boolean, interactive: Boolean,
                 inCarhos: Boolean, working: Boolean): Boolean =
        !working && !(interactive && inCarhos) && (!automatic || enabled && !interactive)

    fun busy(ctx: Context, automatic: Boolean): Boolean {
        val screenOn = ctx.getSystemService(android.os.PowerManager::class.java).isInteractive
        return !canStart(automatic, Prefs(ctx).autoUpdate, screenOn, PlateService.carhosVisible,
            Status.speaking || Announcer.isPlaying() || Intakes.recent() || PhotoMms.isSending())
    }
}
