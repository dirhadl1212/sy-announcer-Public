package kr.sy.announcer

import android.app.Activity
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
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
        c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-cache")
        c.instanceFollowRedirects = false
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) return null
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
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
                if (a.optString("state") != "uploaded" || a.optString("browser_download_url") != "https://github.com/$REPO/releases/download/$tag/$name") continue
                when (name) {
                    "sy-announcer.apk" -> {
                        main = a.getString("browser_download_url")
                        hash = ReleaseChecks.digestFromApi(a.optString("digest")) ?: return null
                    }
                    "sy-caller.apk" -> caller = a.getString("browser_download_url")
                    // PC만 바뀐 릴리스는 앱 버전이 그대로 → 쓸데없는 업데이트 안 함
                    "android-code.txt" -> {
                        // 일반 배포는 태그와 같은 번호다. 일치하면 추가 요청을 생략한다.
                        code = ReleaseChecks.androidCode(code, a.optString("digest")) {
                            readText(a.getString("browser_download_url"))
                        } ?: return null
                    }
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
        if (status == PackageInstaller.STATUS_SUCCESS) {
            File(folder(ctx), "manager-$code.apk").delete()
            if (savedPrefs(ctx).getLong("code", 0) == code.toLong()) forget(ctx)
            manualCode = 0
            if (!entry.active && current.release?.code == code.toLong())
                render(ctx, Result(current.release, Action.CHECK, "버전 $code 설치가 완료됐습니다."))
            return
        }
        // 사용자가 방금 '지금 설치'를 누른 경우에만 전면에서 시스템 승인을 한 번 연다.
        val manual = manualCode == code
        manualCode = 0
        val a = foreground
        if (!entry.active && current.release?.code == code.toLong()) {
            render(ctx, current.copy(action = Action.INSTALL, text = if (pending) "설치 승인 대기 중"
                else "설치를 마치지 못했습니다. 다시 시도할 수 있습니다."))
        }
        if (pending && manual && a != null && !a.isFinishing && !a.isDestroyed && !Updates.busy(a, false))
            UpdateInstall.confirm(a, code)
    }

    private fun submit(ctx: Context, r: Release, file: File, automatic: Boolean): Boolean {
        val p = state(ctx)
        val code = r.code.toInt()
        if (automatic && (!Prefs(ctx).autoUpdate || Build.VERSION.SDK_INT < 31 ||
            !UpdateInstall.allowed(ctx))) return false
        if (p.getInt("code", -1) == code) {
            if (automatic && (p.getBoolean("approval", false) || p.getBoolean("manualOnly", false))) return false
            if (waiting(ctx, code)) return true
        }
        if (Updates.busy(ctx, automatic)) return false
        p.edit().clear().putInt("code", code).putLong("requested", System.currentTimeMillis()).commit()
        val ok = UpdateInstall.start(ctx, file, code, automatic)
        if (!ok) p.edit().remove("requested").apply()
        return ok
    }

    data class ViewState(val text: String, val button: String, val enabled: Boolean, val percent: Int? = null)

    private enum class Action { CHECK, DOWNLOAD, INSTALL, CONFIRM, CALLER }
    private data class Result(val release: Release?, val action: Action, val text: String)
    private val entry = UpdateEntry()
    private var current = Result(null, Action.CHECK, "새 버전 확인 중…")
    private var shown = ViewState("새 버전 확인 중…", "확인 중", false)
    private var observer: ((ViewState) -> Unit)? = null
    private var foreground: Activity? = null
    private var manualCode = 0
    private val idleRunning = AtomicBoolean(false)

    private fun show(view: ViewState) {
        shown = view
        observer?.invoke(view)
    }

    private fun render(ctx: Context, result: Result) {
        current = result
        val r = result.release
        val p = state(ctx)
        if (result.action == Action.INSTALL && r != null && p.getInt("code", -1).toLong() == r.code) {
            if (p.getBoolean("approval", false)) {
                current = result.copy(action = Action.CONFIRM)
                show(ViewState("버전 ${r.code} 설치 승인이 필요합니다.", "설치 승인", true))
                return
            }
            if (waiting(ctx, r.code.toInt())) {
                show(ViewState("버전 ${r.code} 설치 요청을 처리하고 있습니다.", "상태 확인", true))
                current = result.copy(action = Action.CHECK)
                return
            }
        }
        val label = when (result.action) {
            Action.CHECK -> if (r == null) "다시 확인" else "업데이트 확인"
            Action.DOWNLOAD -> "지금 다운로드"
            Action.INSTALL -> if (UpdateInstall.allowed(ctx)) "지금 설치" else "설치 권한 설정"
            Action.CONFIRM -> "설치 승인"
            Action.CALLER -> "연락 도우미 업데이트"
        }
        show(ViewState(result.text, label, true))
    }

    /** 첫 실행과 다른 앱에서 복귀하는 경우 모두 즉시 조회한다. */
    fun enter(activity: Activity, fromNotification: Boolean, observer: (ViewState) -> Unit) {
        foreground = activity
        this.observer = observer
        if (entry.active) observer(shown)
        else checkNow(activity.applicationContext, fromNotification = fromNotification)
    }

    fun leave(observer: (ViewState) -> Unit) {
        if (this.observer === observer) {
            this.observer = null
            foreground = null
            manualCode = 0
        }
    }

    fun setEnabled(activity: Activity, enabled: Boolean) {
        Prefs(activity).autoUpdate = enabled
        if (enabled && !entry.active) checkNow(activity.applicationContext)
    }

    fun action(activity: Activity) {
        if (entry.active || foreground !== activity) return
        val ctx = activity.applicationContext
        val r = current.release
        when (current.action) {
            Action.CHECK -> checkNow(ctx)
            Action.DOWNLOAD -> checkNow(ctx, requested = r)
            Action.CONFIRM, Action.INSTALL -> {
                if (r == null) { checkNow(ctx); return }
                if (Updates.busy(ctx, false)) {
                    Toast.makeText(activity, "진행 중인 입고·방송·사진 문자 작업을 마친 뒤 다시 눌러 주세요.", Toast.LENGTH_LONG).show()
                    return
                }
                if (!UpdateInstall.allowed(ctx)) {
                    runCatching {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")))
                    }.onFailure { Toast.makeText(activity, "기기 설정에서 앱 설치 권한을 확인하세요.", Toast.LENGTH_LONG).show() }
                    return
                }
                if (current.action == Action.CONFIRM) {
                    if (UpdateInstall.confirm(activity, r.code.toInt())) return
                    state(ctx).edit().putBoolean("approval", false).apply()
                }
                installNow(ctx, r)
            }
            Action.CALLER -> {
                val link = r?.callerUrl ?: return
                if (!entry.begin()) return
                show(ViewState("연락 도우미 다운로드 중…", "다운로드 중", false))
                io.execute {
                    val file = runCatching { download(ctx, link, "sy-caller-${r.code}.apk", null) }.getOrNull()
                    main.post {
                        entry.finish()
                        render(ctx, current.copy(text = if (file == null) "연락 도우미를 받지 못했습니다." else "연락 도우미 다운로드 완료"))
                        if (file != null) install(foreground ?: ctx, file, Contact.HELPER_PKG)
                    }
                }
            }
        }
    }

    private fun checkNow(ctx: Context, requested: Release? = null, fromNotification: Boolean = false) {
        if (!entry.begin()) return
        show(ViewState(if (requested != null) "다운로드 준비 중…" else if (fromNotification)
            "알림의 업데이트 확인 중…" else "새 버전 확인 중…", "확인 중", false))
        io.execute {
            val result = runCatching { checkRelease(ctx, requested) }.getOrElse {
                Result(null, Action.CHECK, "업데이트 확인에 실패했습니다. 연결 상태를 확인해 주세요.")
            }
            main.post {
                entry.finish()
                render(ctx, result)
            }
            // 본체 결과부터 전달한 후 별도 앱은 기존처럼 설치 알림만 제공한다.
            if (result.release != null && Prefs(ctx).autoUpdate && requested == null) {
                runCatching { companions(ctx, result.release) }
            }
        }
    }

    private fun checkRelease(ctx: Context, requested: Release?): Result {
        val r = requested ?: runCatching { latest() }.getOrNull()
        if (r == null) {
            val saved = saved(ctx)
            return if (saved != null && valid(ctx, local(ctx, saved), saved))
                Result(saved, Action.INSTALL, "최신 버전 확인 실패 · 이전에 받은 ${saved.code} 버전을 설치할 수 있습니다.")
            else Result(null, Action.CHECK, "새 버전을 확인하지 못했습니다. 인터넷 연결을 확인해 주세요.")
        }
        val installed = currentCode(ctx)
        val file = local(ctx, r)
        val verified = r.code > installed && valid(ctx, file, r)
        when (UpdateEntry.decide(installed, r.code, verified, Prefs(ctx).autoUpdate, requested != null)) {
            UpdateEntry.Next.CURRENT -> {
                forget(ctx)
                folder(ctx).listFiles()?.forEach { it.delete() }
                if (r.callerUrl != null && helperCode(ctx)?.let { it < Contact.HELPER_VERSION } == true)
                    return Result(r, Action.CALLER, "본체는 최신 버전입니다. 연락 도우미 업데이트가 있습니다.")
                return Result(r, Action.CHECK, "최신 버전을 사용 중입니다.")
            }
            UpdateEntry.Next.OFFER -> return Result(r, Action.DOWNLOAD, "버전 ${r.code} 다운로드 가능")
            UpdateEntry.Next.FETCH -> {
                var last = -1
                val progress: (Int) -> Unit = { pct ->
                    if (pct != last) {
                        last = pct
                        main.post { show(ViewState("버전 ${r.code} 다운로드 중", "다운로드 중", false, pct)) }
                    }
                }
                progress(0)
                val temp = download(ctx, r.apkUrl, "pending.apk", progress, folder(ctx))
                    ?: return Result(r, Action.DOWNLOAD, "다운로드에 실패했습니다. 다시 시도해 주세요.")
                main.post { show(ViewState("다운로드 파일과 서명을 확인하고 있습니다.", "검증 중", false)) }
                if (!valid(ctx, temp, r) || !temp.renameTo(file)) {
                    temp.delete()
                    return Result(null, Action.CHECK, "업데이트 파일을 확인하지 못해 설치를 중단했습니다.")
                }
            }
            UpdateEntry.Next.READY -> Unit
        }
        savedPrefs(ctx).edit().putLong("code", r.code).putString("digest", r.digest).apply()
        folder(ctx).listFiles()?.filter { it != file }?.forEach { it.delete() }
        if (Prefs(ctx).autoUpdate) runCatching { AnnounceService.staged(ctx) }
        if (state(ctx).getLong("notified", 0L) != r.code && !pendingOrDeclined(ctx, r.code.toInt())) {
            runCatching {
                if (ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                    notifyManual(ctx, r)
                    state(ctx).edit().putLong("notified", r.code).apply()
                }
            }
        }
        return Result(r, Action.INSTALL, "버전 ${r.code} 다운로드 완료 · 설치할 수 있습니다.")
    }

    private fun installNow(ctx: Context, r: Release) {
        if (!entry.begin()) return
        manualCode = r.code.toInt()
        show(ViewState("설치 파일 확인 중…", "설치 준비 중", false))
        io.execute {
            val f = local(ctx, r)
            val valid = valid(ctx, f, r)
            val ok = valid && runCatching { submit(ctx, r, f, false) }.getOrDefault(false)
            main.post {
                entry.finish()
                if (!ok) manualCode = 0
                render(ctx, when {
                    !valid -> Result(null, Action.CHECK, "파일을 다시 받아야 합니다.")
                    !ok -> Result(r, Action.INSTALL, "설치를 시작하지 못했습니다. 잠시 후 다시 눌러 주세요.")
                    else -> Result(r, Action.INSTALL, "버전 ${r.code} 설치 요청을 보냈습니다.")
                })
            }
        }
    }

    private fun savedPrefs(ctx: Context) = ctx.getSharedPreferences("manager-staged", Context.MODE_PRIVATE)
    private fun local(ctx: Context, r: Release) = File(folder(ctx), "manager-${r.code}.apk")
    private fun forget(ctx: Context) {
        savedPrefs(ctx).edit().clear().apply()
        ctx.getSystemService(NotificationManager::class.java).cancel(2)
    }
    private fun saved(ctx: Context): Release? {
        val p = savedPrefs(ctx)
        val code = p.getLong("code", 0L)
        if (code <= BuildConfig.VERSION_CODE || code > Int.MAX_VALUE) return null
        val digest = ReleaseChecks.digestFromApi("sha256:" + p.getString("digest", "")) ?: return null
        // 로컬 전용 정보로는 다운로드 주소를 만들지 않는다.
        return Release(code, code.toString(), "", "", null, digest)
    }

    private fun pendingOrDeclined(ctx: Context, code: Int): Boolean {
        val p = state(ctx)
        return p.getInt("code", -1) == code &&
            (p.getBoolean("approval", false) || p.getBoolean("manualOnly", false))
    }

    private fun waiting(ctx: Context, code: Int): Boolean {
        val p = state(ctx)
        return p.getInt("code", -1) == code &&
            System.currentTimeMillis() - p.getLong("requested", 0L) in 0L until 120_000L
    }

    /** 화면이 꺼진 뒤에만 호출한다. 서버 요청 없이, 이전에 받은 파일을 다시 검증한다. */
    fun tryStaged(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val r = saved(app) ?: return false
        val code = r.code.toInt()
        if (!Prefs(app).autoUpdate || Build.VERSION.SDK_INT < 31 || !UpdateInstall.allowed(app) ||
            pendingOrDeclined(app, code)) return false
        if (entry.active || waiting(app, code) || Updates.busy(app, true) ||
            !idleRunning.compareAndSet(false, true)) return true
        io.execute {
            try {
                if (saved(app) != r) return@execute
                val f = local(app, r)
                if (!valid(app, f, r)) { forget(app); return@execute }
                if (!submit(app, r, f, true) && !Updates.busy(app, true))
                    state(app).edit().putInt("code", code).putBoolean("manualOnly", true).apply()
            } catch (_: Exception) {
                // 다음 앱 진입에서 사용자가 설치할 수 있도록 보관한다.
                state(app).edit().putInt("code", code).putBoolean("manualOnly", true).apply()
            } finally { idleRunning.set(false) }
        }
        return true
    }

    private var companionsFor = 0L
    private fun companions(ctx: Context, r: Release) {
        if (companionsFor == r.code) return
        val helper = helperCode(ctx)
        if (helper != null && helper < Contact.HELPER_VERSION && r.callerUrl != null) {
            val apk = download(ctx, r.callerUrl, "sy-caller-${r.code}.apk", null) ?: return
            install(ctx, apk, Contact.HELPER_PKG)
        }
        val reader = AccessKeeper.readerCode(ctx)
        if (reader != null && reader < AccessKeeper.READER_VERSION) {
            val apk = download(ctx, AccessKeeper.READER_URL, "sy-reader-${AccessKeeper.READER_VERSION}.apk", null) ?: return
            install(ctx, apk, AccessKeeper.READER_PKG)
        }
        companionsFor = r.code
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
            .setContentTitle("성열카 매니저 ${r.code} 다운로드 완료")
            .setContentText("앱에서 지금 설치할 수 있습니다.")
            .setContentIntent(open).setAutoCancel(true).build())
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

    fun androidCode(tag: Long, rawDigest: String, fetch: () -> String?): Long? {
        val digest = digestFromApi(rawDigest) ?: return null
        fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        if (sha("$tag\n") == digest) return tag
        val data = fetch() ?: return null
        if (sha(data) != digest) return null
        return data.trim().toLongOrNull()?.takeIf { it in 1L..tag }
    }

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

/** 이 상태는 전면 화면에서만 바꾼다. 진행 중인 작업만 공유하고 완료 시각으로 조회를 막지 않는다. */
internal class UpdateEntry {
    enum class Next { CURRENT, OFFER, FETCH, READY }
    var active = false
        private set

    fun begin(): Boolean {
        if (active) return false
        active = true
        return true
    }

    fun finish() { active = false }

    companion object {
        fun decide(installed: Long, published: Long, verified: Boolean,
                   automatic: Boolean, requested: Boolean) = when {
            published <= installed -> Next.CURRENT
            verified -> Next.READY
            automatic || requested -> Next.FETCH
            else -> Next.OFFER
        }
    }
}
