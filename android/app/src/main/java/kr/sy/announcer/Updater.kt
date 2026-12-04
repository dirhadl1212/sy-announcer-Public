package kr.sy.announcer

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
 * 새 버전이 있으면 받아서 설치 화면을 띄운다.
 * (안드로이드 규칙상 마지막 '설치' 버튼 한 번은 사람이 눌러야 함)
 */
object Updater {
    private const val REPO = "dirhadl1212/sy-announcer-Public"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val CH = "update"
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    data class Release(val code: Long, val name: String, val notes: String, val apkUrl: String)

    @Suppress("DEPRECATION")
    fun currentCode(c: Context): Long {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        return if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    private fun latest(): Release? {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) return null
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            val code = o.optString("tag_name").trimStart('v', 'V').toLongOrNull() ?: return null
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    return Release(code, o.optString("name"), o.optString("body"), a.getString("browser_download_url"))
                }
            }
            return null
        } finally { c.disconnect() }
    }

    /** 방송 서비스가 몇 시간마다 조용히 확인 → 새 버전이면 알림 */
    fun checkInBackground(ctx: Context) {
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        if (now - prefs.lastUpdateCheck < 3 * 60 * 60 * 1000L) return
        prefs.lastUpdateCheck = now
        io.execute {
            val r = try { latest() } catch (_: Exception) { null } ?: return@execute
            if (r.code <= currentCode(ctx)) return@execute
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, "앱 업데이트", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                ctx, 7,
                Intent(ctx, MainActivity::class.java).putExtra("update", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            nm.notify(2, Notification.Builder(ctx, CH)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("안내방송 앱 새 버전 (${r.name})")
                .setContentText("눌러서 업데이트하세요")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        }
    }

    /** 설정 화면을 열 때 / '업데이트 확인' 버튼 */
    fun check(a: Activity, silent: Boolean) {
        io.execute {
            val r = try { latest() } catch (_: Exception) { null }
            main.post {
                if (a.isFinishing) return@post
                if (r != null && r.code > currentCode(a)) offer(a, r)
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
            .setPositiveButton("업데이트") { _, _ -> download(a, r) }
            .setNegativeButton("나중에", null)
            .show()
    }

    private fun download(a: Activity, r: Release) {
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
            val dir = File(a.getExternalFilesDir(null), "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "sy-announcer-${r.code}.apk")
            val ok = try {
                val c = URL(r.apkUrl).openConnection() as HttpURLConnection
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
                            if (total > 0) { val p = (done * 100 / total).toInt(); main.post { bar.progress = p } }
                        }
                    }
                }
                c.disconnect()
                true
            } catch (_: Exception) { false }
            main.post {
                dlg.dismiss()
                if (!ok) {
                    Toast.makeText(a, "받다가 끊겼습니다. 잠시 뒤 다시 해 주세요.", Toast.LENGTH_LONG).show()
                    return@post
                }
                val uri = FileProvider.getUriForFile(a, "${a.packageName}.files", out)
                a.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
