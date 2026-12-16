package kr.sy.announcer

import kotlin.concurrent.thread
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * GitHub(dirhadl1212/sy-announcer-Public)에 올라온 최신 버전을 확인하고
 * 새 버전이 있으면 미리 받아 두고 '설치' 확인 화면/알림을 띄운다 (전화·문자 도우미도 같이).
 */
object Updater {
    private const val REPO = "dirhadl1212/sy-announcer-Public"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val CH = "update"
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    data class Release(val code: Long, val name: String, val notes: String, val apkUrl: String, val callerUrl: String?)

    @Suppress("DEPRECATION")
    fun currentCode(c: Context): Long {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        return if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    @Suppress("DEPRECATION")
    private fun helperCode(c: Context): Long? = try {
        val pi = c.packageManager.getPackageInfo(Contact.HELPER_PKG, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    } catch (_: Exception) { null }

    private fun latest(): Release? {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) return null
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            var code = o.optString("tag_name").trimStart('v', 'V').toLongOrNull() ?: return null
            val assets = o.optJSONArray("assets") ?: return null
            var main: String? = null
            var caller: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                when (a.optString("name")) {
                    "sy-announcer.apk" -> main = a.getString("browser_download_url")
                    "sy-caller.apk" -> caller = a.getString("browser_download_url")
                    // PC만 바뀐 릴리스는 앱 버전이 그대로 → 쓸데없는 업데이트 안 함
                    "android-code.txt" -> readText(a.getString("browser_download_url"))?.trim()?.toLongOrNull()?.let { code = it }
                }
            }
            return Release(code, o.optString("name"), o.optString("body"), main ?: return null, caller)
        } finally { c.disconnect() }
    }

    private fun readText(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.connectTimeout = 8000; c.readTimeout = 8000
        try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() }
    } catch (_: Exception) { null }

    @Volatile private var busy = false

    /**
     * 방송 서비스가 10분마다 조용히 확인 → 새 버전이면 받아서 바로 설치 (전화·문자 도우미도 같이).
     * 안드로이드 12 이상은 한 번 이 앱으로 설치한 뒤부터 '설치' 버튼 없이 저절로 설치됨.
     * 그래도 확인을 요구하면 알림으로 알려 줌.
     */
    fun checkInBackground(ctx: Context) {
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        if (now - prefs.lastUpdateCheck < 10 * 60 * 1000L) return
        prefs.lastUpdateCheck = now
        val app = ctx.applicationContext
        io.execute { autoUpdate(app) }
    }

    private fun autoUpdate(ctx: Context) {
        if (busy) return
        busy = true
        try {
            val r = latest() ?: return
            val me = currentCode(ctx)
            val helper = helperCode(ctx)
            // 도우미 먼저 (내 앱을 설치하면 이 앱이 바로 꺼지므로)
            if (helper != null && helper < Contact.HELPER_VERSION && r.callerUrl != null) {
                val f = download(ctx, r.callerUrl, "sy-caller-${r.code}.apk", null)
                if (f != null) { install(ctx, f, Contact.HELPER_PKG); Thread.sleep(20_000) }
            }
            // 차번호 인식 앱은 정말 바뀌었을 때만 (평소엔 안 건드려야 접근성이 안 꺼짐)
            val reader = AccessKeeper.readerCode(ctx)
            if (reader != null && reader < AccessKeeper.READER_VERSION) {
                val f = download(ctx, AccessKeeper.READER_URL, "sy-reader-${AccessKeeper.READER_VERSION}.apk", null)
                if (f != null) { install(ctx, f, AccessKeeper.READER_PKG); Thread.sleep(20_000) }
            }
            if (r.code > me) {
                if (!ctx.packageManager.canRequestPackageInstalls()) { notifyManual(ctx, r); return }
                val f = download(ctx, r.apkUrl, "sy-announcer-${r.code}.apk", null) ?: return
                install(ctx, f, ctx.packageName)
            }
        } catch (_: Exception) {
        } finally { busy = false }
    }

    /** '성열카 차번호 인식' 새 버전 받아서 설치 화면 띄우기 (설정 화면 '업데이트' 버튼) */
    fun installReader(ctx: Context, done: (Boolean) -> Unit) {
        thread {
            val f = try { download(ctx, AccessKeeper.READER_URL, "sy-reader-${System.currentTimeMillis()}.apk", null) } catch (_: Exception) { null }
            if (f != null) install(ctx, f, AccessKeeper.READER_PKG)
            android.os.Handler(android.os.Looper.getMainLooper()).post { done(f != null) }
        }
    }

    private fun notifyManual(ctx: Context, r: Release) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "앱 업데이트", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 7,
            Intent(ctx, MainActivity::class.java).putExtra("update", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        nm.notify(2, Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("안내방송 앱 새 버전 (${r.name})")
            .setContentText("눌러서 업데이트하세요")
            .setContentIntent(open).setAutoCancel(true).build())
    }

    /** 설정 화면을 열 때 / '업데이트 확인' 버튼 */
    fun check(a: Activity, silent: Boolean) {
        io.execute {
            val r = try { latest() } catch (_: Exception) { null }
            val helperOld = r != null && (helperCode(a)?.let { it < Contact.HELPER_VERSION } == true)
            main.post {
                if (a.isFinishing) return@post
                if (r != null && (r.code > currentCode(a) || helperOld)) offer(a, r)
                else if (!silent) Toast.makeText(
                    a, if (r == null) "업데이트를 확인하지 못했습니다 (인터넷 확인)" else "지금이 최신 버전입니다", Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun offer(a: Activity, r: Release) {
        AlertDialog.Builder(a)
            .setTitle("새 버전이 있습니다")
            .setMessage("${r.name}\n\n${r.notes.take(400)}\n\n지금 업데이트할까요? 설정은 그대로 유지됩니다.")
            .setPositiveButton("업데이트") { _, _ -> manual(a, r) }
            .setNegativeButton("나중에", null)
            .show()
    }

    private fun manual(a: Activity, r: Release) {
        if (!a.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(a)
                .setMessage("처음 한 번만, 이 앱이 업데이트를 설치할 수 있게 허용해 주세요.\n다음 화면에서 '이 출처 허용'을 켜고 돌아와 업데이트를 다시 누르세요.")
                .setPositiveButton("허용하러 가기") { _, _ ->
                    a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
                }
                .setNegativeButton("취소", null).show()
            return
        }
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; setPadding(48, 24, 48, 24)
        }
        val dlg = AlertDialog.Builder(a).setTitle("새 버전 받는 중…").setView(bar).setCancelable(false).show()
        io.execute {
            val helper = helperCode(a)
            if (helper != null && helper < Contact.HELPER_VERSION && r.callerUrl != null) {
                download(a, r.callerUrl, "sy-caller-${r.code}.apk") { p -> main.post { bar.progress = p / 2 } }
                    ?.let { install(a, it, Contact.HELPER_PKG); Thread.sleep(8000) }
            }
            val f = if (r.code > currentCode(a))
                download(a, r.apkUrl, "sy-announcer-${r.code}.apk") { p -> main.post { bar.progress = 50 + p / 2 } }
            else null
            main.post {
                dlg.dismiss()
                if (r.code > currentCode(a) && f == null) {
                    Toast.makeText(a, "받다가 끊겼습니다. 잠시 뒤 다시 해 주세요.", Toast.LENGTH_LONG).show()
                }
            }
            if (f != null) install(a, f, a.packageName)
        }
    }

    private fun download(ctx: Context, url: String, name: String, progress: ((Int) -> Unit)?): File? {
        val dir = File(ctx.getExternalFilesDir(null), "updates").apply { mkdirs() }
        val out = File(dir, name)
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = true
            c.connectTimeout = 15000; c.readTimeout = 30000
            val total = c.contentLengthLong
            c.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) progress?.invoke((done * 100 / total).toInt())
                    }
                }
            }
            c.disconnect()
            out
        } catch (_: Exception) { out.delete(); null }
    }

    /** 받아 둔 설치 파일로 안드로이드 기본 설치 화면 열기 (앱이 화면에 없으면 알림으로) */
    private fun install(ctx: Context, apk: File, pkg: String) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val who = when (pkg) {
            Contact.HELPER_PKG -> "성열카 매니저 도우미"
            AccessKeeper.READER_PKG -> "성열카 차번호 인식"
            else -> "성열카 매니저"
        }
        if (ctx is Activity) { main.post { try { ctx.startActivity(view) } catch (_: Exception) {} }; return }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "앱 업데이트", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, pkg.hashCode(), view,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(pkg.hashCode(), Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("$who 새 버전 받아 둠")
            .setContentText("눌러서 '설치'만 누르세요")
            .setContentIntent(pi).setAutoCancel(true).build())
    }
}
