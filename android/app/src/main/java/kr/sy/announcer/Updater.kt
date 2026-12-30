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
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.os.Build
import android.os.SystemClock
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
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

    data class Release(val code: Long, val name: String, val notes: String, val apkUrl: String, val callerUrl: String?, val digest: String)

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
        c.instanceFollowRedirects = false
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) return null
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val tag = o.optString("tag_name")
            if (!tag.matches(Regex("[vV]?[0-9]+"))) return null
            var code = tag.trimStart('v','V').toLongOrNull() ?: return null
            var hash: String? = null
            val assets = o.optJSONArray("assets") ?: return null
            var main: String? = null
            var caller: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (a.optString("browser_download_url") != "https://github.com/$REPO/releases/download/$tag/$name") continue
                when (name) {
                    "sy-announcer.apk" -> {
                        main = a.getString("browser_download_url")
                        hash = ReleaseChecks.digestFromApi(a.optString("digest")) ?: return null
                    }
                    "sy-caller.apk" -> caller = a.getString("browser_download_url")
                    // PC만 바뀐 릴리스는 앱 버전이 그대로 → 쓸데없는 업데이트 안 함
                    "android-code.txt" -> readText(a.getString("browser_download_url"))?.trim()?.toLongOrNull()?.let { code = it } ?: return null
                }
            }
            if (code !in 1L..Int.MAX_VALUE.toLong()) return null
            return Release(code, o.optString("name"), o.optString("body"), main ?: return null, caller, hash ?: return null)
        } finally { c.disconnect() }
    }

    private fun readText(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.connectTimeout = 8000; c.readTimeout = 8000
        try {
            check(c.responseCode == 200 && c.url.protocol == "https")
            c.inputStream.bufferedReader().use { reader ->
                val result = StringBuilder()
                while (true) {
                    val ch = reader.read()
                    if (ch < 0) break
                    check(result.length < 64)
                    result.append(ch.toChar())
                }
                result.toString()
            }
        } finally { c.disconnect() }
    } catch (_: Exception) { null }

    private val running = AtomicBoolean()
    private val started = SystemClock.elapsedRealtime()
    private const val PERIOD = 600_000L
    private fun state(ctx: Context) = ctx.getSharedPreferences("auto-install", Context.MODE_PRIVATE)
    private fun folder(ctx: Context) = File(ctx.cacheDir, "manager-updates").apply { mkdirs() }

    @Suppress("DEPRECATION")
    private fun valid(ctx: Context, file: File, release: Release): Boolean = runCatching {
        if (!file.isFile || release.code <= currentCode(ctx)) return false
        if (!ReleaseChecks.matches(file, release.digest)) return false
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archived = pm.getPackageArchiveInfo(file.path, flags) ?: return false
        if (archived.packageName != ctx.packageName) return false
        val version = if (Build.VERSION.SDK_INT >= 28) archived.longVersionCode else archived.versionCode.toLong()
        if (version != release.code) return false
        fun certs(info: PackageInfo) = if (Build.VERSION.SDK_INT >= 28)
            info.signingInfo?.apkContentsSigners?.toSet() else info.signatures?.toSet()
        val expected = certs(pm.getPackageInfo(ctx.packageName, flags))
        !expected.isNullOrEmpty() && certs(archived) == expected
    }.getOrDefault(false)

    private fun staged(ctx: Context, r: Release, progress: ((Int) -> Unit)?): File? {
        val dir = folder(ctx)
        val target = File(dir, "manager-${r.code}.apk")
        dir.listFiles()?.filter { it != target }?.forEach { it.delete() }
        if (valid(ctx, target, r)) return target
        target.delete()
        val temp = download(ctx, r.apkUrl, "pending.apk", progress, dir) ?: return null
        if (valid(ctx, temp, r) && temp.renameTo(target)) return target
        temp.delete()
        return null
    }

    /** 설치 관리자의 승인 대기·취소를 기억해 같은 설치를 자동으로 반복하지 않는다. */
    fun installResult(ctx: Context, code: Int, status: Int) {
        val p = state(ctx)
        if (p.getInt("code", -1) != code) return
        val pending = status == PackageInstaller.STATUS_PENDING_USER_ACTION
        p.edit().putBoolean("approval", pending).putBoolean("manualOnly", !pending && status != PackageInstaller.STATUS_SUCCESS)
            .remove("requested").apply()
        if (pending || status == PackageInstaller.STATUS_SUCCESS) {
            ctx.getSystemService(NotificationManager::class.java).cancel(2)
        }
        if (status == PackageInstaller.STATUS_SUCCESS) File(folder(ctx), "manager-$code.apk").delete()
    }

    private fun submit(ctx: Context, r: Release, file: File, automatic: Boolean): Boolean {
        val p = state(ctx)
        val code = r.code.toInt()
        if (automatic && (!Prefs(ctx).autoUpdate || Build.VERSION.SDK_INT < 31 ||
            !UpdateInstall.allowed(ctx) || SystemClock.elapsedRealtime() - started < 90_000L)) return false
        if (p.getInt("code", -1) == code) {
            if (automatic && (p.getBoolean("approval", false) || p.getBoolean("manualOnly", false))) return false
            if (System.currentTimeMillis() - p.getLong("requested", 0L) in 0L until 120_000L) return true
        }
        if (Updates.busy(ctx, automatic)) return false
        p.edit().clear().putInt("code", code).putLong("requested", System.currentTimeMillis()).commit()
        val ok = UpdateInstall.start(ctx, file, code, automatic)
        if (!ok) p.edit().remove("requested").apply()
        return ok
    }

    /** 서비스의 1분 타이머에서 10분 간격으로 확인한다. 화면 사용 중에는 다운로드만 한다. */
    @Synchronized fun checkInBackground(ctx: Context) {
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        if (!prefs.autoUpdate || now - prefs.lastUpdateCheck in 0L until PERIOD || !running.compareAndSet(false, true)) return
        prefs.lastUpdateCheck = now
        val app = ctx.applicationContext
        io.execute {
            try { autoUpdate(app) } catch (_: Exception) { /* 다음 주기에 재시도 */ }
            finally { running.set(false) }
        }
    }

    private fun autoUpdate(ctx: Context) {
        val r = latest() ?: return
        if (!Prefs(ctx).autoUpdate) return
        // 별도 앱은 기존처럼 시스템 설치 화면을 여는 알림만 제공한다.
        val helper = helperCode(ctx)
        if (helper != null && helper < Contact.HELPER_VERSION && r.callerUrl != null) {
            download(ctx, r.callerUrl, "sy-caller-${r.code}.apk", null)?.let { install(ctx, it, Contact.HELPER_PKG) }
        }
        val reader = AccessKeeper.readerCode(ctx)
        if (reader != null && reader < AccessKeeper.READER_VERSION) {
            download(ctx, AccessKeeper.READER_URL, "sy-reader-${AccessKeeper.READER_VERSION}.apk", null)
                ?.let { install(ctx, it, AccessKeeper.READER_PKG) }
        }
        if (r.code <= currentCode(ctx)) {
            folder(ctx).listFiles()?.forEach { it.delete() }
            return
        }
        val apk = staged(ctx, r, null) ?: return
        if (!Prefs(ctx).autoUpdate) return
        val p = state(ctx)
        if (p.getInt("code", -1) == r.code.toInt() &&
            (p.getBoolean("approval", false) || p.getBoolean("manualOnly", false))) return
        if (!submit(ctx, r, apk, true) && p.getLong("notified", 0L) != r.code) {
            notifyManual(ctx, r)
            if (ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
                p.edit().putLong("notified", r.code).apply()
        }
    }

    /** '성열카 차번호 인식' 새 버전 받아서 설치 화면 띄우기 (설정 화면 '업데이트' 버튼) */
    fun installReader(ctx: Context, done: (Boolean) -> Unit) {
        io.execute {
            val success = runCatching {
                val f = download(ctx, AccessKeeper.READER_URL, "sy-reader-${AccessKeeper.READER_VERSION}.apk", null)
                    ?: return@runCatching false
                install(ctx, f, AccessKeeper.READER_PKG)
                true
            }.getOrDefault(false)
            main.post { done(success) }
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
            .setOnlyAlertOnce(true)
            .setContentTitle("성열카 매니저 새 버전 (${r.name})")
            .setContentText("눌러서 업데이트하세요")
            .setContentIntent(open).setAutoCancel(true).build())
    }

    /** 설정 화면을 열 때 / '업데이트 확인' 버튼 */
    fun check(a: Activity, silent: Boolean) {
        if (silent) { checkInBackground(a); return }
        if (state(a).getBoolean("approval", false)) {
            if (Updates.busy(a, false)) {
                Toast.makeText(a, "입고·방송을 마친 뒤 다시 눌러 주세요.", Toast.LENGTH_LONG).show()
                return
            }
            if (UpdateInstall.confirm(a)) return
            state(a).edit().putBoolean("approval", false).apply()
        }
        io.execute {
            val r = try { latest() } catch (_: Exception) { null }
            val helperOld = r != null && (helperCode(a)?.let { it < Contact.HELPER_VERSION } == true)
            main.post {
                if (a.isFinishing || a.isDestroyed) return@post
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
        if (!UpdateInstall.allowed(a)) {
            AlertDialog.Builder(a)
                .setMessage("처음 한 번만, 이 앱이 업데이트를 설치할 수 있게 허용해 주세요.\n다음 화면에서 '이 출처 허용'을 켜고 돌아와 업데이트를 다시 누르세요.")
                .setPositiveButton("허용하러 가기") { _, _ ->
                    runCatching {
                        a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
                    }.onFailure { Toast.makeText(a, "기기 설정에서 앱 설치 권한을 확인하세요.", Toast.LENGTH_LONG).show() }
                }
                .setNegativeButton("취소", null).show()
            return
        }
        if (!running.compareAndSet(false, true)) {
            Toast.makeText(a, "이미 업데이트를 확인하고 있습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; setPadding(48, 24, 48, 24)
        }
        val dlg = AlertDialog.Builder(a).setTitle("업데이트 확인 중…").setView(bar).setCancelable(false).show()
        io.execute {
            val ok = runCatching {
                val helper = helperCode(a)
                if (helper != null && helper < Contact.HELPER_VERSION && r.callerUrl != null) {
                    download(a, r.callerUrl, "sy-caller-${r.code}.apk", { p -> main.post { bar.progress = p / 2 } })
                        ?.let { install(a, it, Contact.HELPER_PKG) }
                }
                if (r.code <= currentCode(a)) return@runCatching true
                val f = staged(a, r) { p -> main.post { bar.progress = p } } ?: return@runCatching false
                submit(a, r, f, false)
            }.getOrDefault(false)
            running.set(false)
            main.post {
                if (a.isFinishing || a.isDestroyed) return@post
                dlg.dismiss()
                if (!ok) Toast.makeText(a, "작업이 끝난 뒤 연결 상태와 설치 권한을 확인하고 다시 시도하세요.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun download(ctx: Context, url: String, name: String, progress: ((Int) -> Unit)?,
                         dir: File = File(ctx.getExternalFilesDir(null), "updates")): File? {
        dir.mkdirs()
        val out = File(dir, name)
        if (!url.startsWith("https://github.com/$REPO/releases/")) return null
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.instanceFollowRedirects = true
            c.connectTimeout = 15000; c.readTimeout = 30000
            check(c.responseCode == 200 && c.url.protocol == "https")
            val total = c.contentLengthLong
            val max = 200L * 1024 * 1024
            check(total <= max)
            c.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        check(done <= max)
                        o.write(buf, 0, n)
                        if (total > 0) progress?.invoke((done * 100 / total).toInt())
                    }
                    check(done > 0 && (total <= 0 || done == total))
                }
            }
            out
        } catch (_: Exception) { out.delete(); null } finally { c.disconnect() }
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


/** 공개 배포처에서 HTTPS로 받은 SHA-256이 없거나 파일이 다르면 설치하지 않는다. */
internal object ReleaseChecks {
    fun digestFromApi(value: String): String? =
        if (value.matches(Regex("sha256:[0-9a-f]{64}"))) value.substringAfter(':') else null

    fun matches(file: File, expected: String): Boolean {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expected
    }
}
