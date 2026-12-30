package kr.sy.announcer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 항상 켜져 있는 방송 서비스.
 * - PC에서 오는 방송 요청을 와이파이로 받음
 * - 태블릿이 잠들어도 방송이 나가도록 붙잡아 둠
 */
class AnnounceService : Service() {

    companion object {
        private const val CH = "announce"
        private const val STAGED = "kr.sy.announcer.UPDATE_STAGED"
        private const val IDLE_DELAY = 100_000L
        private const val RETRY_DELAY = 60_000L
        @Volatile var running = false

        /** 화면이 꺼진 동안 다운로드가 끝나도 다음 잠금까지 기다리지 않는다. */
        fun staged(ctx: Context) {
            ctx.sendBroadcast(Intent(STAGED).setPackage(ctx.packageName))
        }

        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, AnnounceService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) {
                // 백그라운드 시작 제한에 걸리면 다음에 앱을 열 때 켜짐
            }
        }

        /** 태블릿의 와이파이 주소 (PC 확장에 입력할 값) */
        fun localIp(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (_: Exception) { null }
    }

    private var server: HttpServer? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    // 버전 조회나 다운로드는 하지 않고, 이미 받아 둔 본체만 유휴 시간에 설치한다.
    private val installStaged = object : Runnable {
        override fun run() {
            if (!running || getSystemService(PowerManager::class.java).isInteractive) return
            if (Updater.tryStaged(this@AnnounceService)) handler.postDelayed(this, RETRY_DELAY)
        }
    }

    private fun scheduleInstall() {
        handler.removeCallbacks(installStaged)
        if (running && !getSystemService(PowerManager::class.java).isInteractive) {
            handler.postDelayed(installStaged, IDLE_DELAY)
        }
    }

    private val idleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> handler.removeCallbacks(installStaged)
                Intent.ACTION_SCREEN_OFF, STAGED -> scheduleInstall()
            }
        }
    }

    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH, "안내방송 대기", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("성열카 매니저 실행 중")
            .setContentText("PC와 태블릿의 방송을 블루투스 스피커로 내보냅니다")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }

        Announcer.get(this) // 음성 엔진 미리 준비

        @Suppress("DEPRECATION")
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sy:wifi").apply { setReferenceCounted(false); acquire() }
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sy:announce").apply { setReferenceCounted(false); acquire() }

        server = HttpServer(this, Prefs.PORT).also { it.start() }
        running = true
        ContextCompat.registerReceiver(this, idleReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(STAGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scheduleInstall()
        Contact.startPolling(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        unregisterReceiver(idleReceiver)
        handler.removeCallbacks(installStaged)
        server?.stop()
        try { wifiLock?.release() } catch (_: Exception) {}
        try { wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}

/** 태블릿을 켜거나 앱을 새로 설치(업데이트)하면 방송 서비스 자동 시작 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AnnounceService.start(context)
        AccessKeeper.ensure(context)
    }
}
