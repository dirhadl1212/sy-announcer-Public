package kr.sy.announcer

import android.content.Context
import android.content.Intent
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 카호스 화면 기록 (입고 자동화가 멈췄을 때 / '화면 기록 모드'일 때 '성열카 차번호 인식'이 넘겨 줌).
 *  - 이 휴대폰에 보관 (files/diag, 최근 300개)
 *  - GitHub 비공개 저장소가 설정돼 있으면 거기에 올림 → 스크린샷 없이 원인을 볼 수 있음
 *    (고객 이름·전화번호가 들어 있으므로 반드시 '비공개' 저장소)
 */
object Diag {
    private const val KEEP = 300
    @Volatile private var uploading = false

    private fun dir(ctx: Context) = File(ctx.filesDir, "diag").apply { mkdirs() }
    private fun sentDir(ctx: Context) = File(dir(ctx), "sent").apply { mkdirs() }

    fun save(ctx: Context, name: String, gz: ByteArray) {
        val safe = name.replace(Regex("[^0-9A-Za-z._-]"), "_").take(80)
        try { File(dir(ctx), "$safe.json.gz").writeBytes(gz) } catch (_: Exception) { return }
        trim(ctx)
        upload(ctx)
    }

    fun pending(ctx: Context) = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".json.gz") }?.sortedBy { it.name }.orEmpty()
    fun sentCount(ctx: Context) = sentDir(ctx).listFiles()?.size ?: 0

    private fun trim(ctx: Context) {
        val all = (pending(ctx) + sentDir(ctx).listFiles().orEmpty()).sortedBy { it.lastModified() }
        if (all.size > KEEP) all.take(all.size - KEEP).forEach { it.delete() }
    }

    /** 안 올린 기록을 GitHub에 올림 (백그라운드). done: 결과 문구 */
    fun upload(ctx: Context, done: ((String) -> Unit)? = null) {
        val app = ctx.applicationContext
        val p = Prefs(app)
        if (p.diagToken.isBlank() || p.diagRepo.isBlank()) { done?.invoke("GitHub 저장소·토큰이 비어 있어 휴대폰에만 보관합니다."); return }
        if (uploading) { done?.invoke("올리는 중입니다…"); return }
        uploading = true
        Thread {
            var ok = 0; var fail = ""
            try {
                for (f in pending(app)) {
                    val err = put(p.diagRepo.trim(), p.diagToken.trim(), "dumps/${day(f.name)}/${f.name}", f.readBytes())
                    if (err == null) { f.renameTo(File(sentDir(app), f.name)); ok++ } else { fail = err; break }
                }
            } catch (e: Exception) { fail = e.message ?: e.javaClass.simpleName }
            finally { uploading = false }
            val msg = when {
                fail.isNotEmpty() -> "✕ 올리기 실패: $fail" + if (ok > 0) " (${ok}개는 올림)" else ""
                ok > 0 -> "✓ 기록 ${ok}개를 올렸습니다."
                else -> "✓ 올릴 기록이 없습니다."
            }
            p.diagStatus = msg
            done?.invoke(msg)
        }.start()
    }

    /** 파일 이름의 날짜 (intake-stop-20261216-153000.json.gz → 2026-12-16) */
    private fun day(name: String): String =
        Regex("(\\d{4})(\\d{2})(\\d{2})-\\d{6}").find(name)?.let { "${it.groupValues[1]}-${it.groupValues[2]}-${it.groupValues[3]}" } ?: "etc"

    /** GitHub 저장소에 파일 하나 올리기. 성공이면 null, 실패면 이유 */
    private fun put(repo: String, token: String, path: String, bytes: ByteArray): String? {
        val enc = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val c = URL("https://api.github.com/repos/$repo/contents/$enc").openConnection() as HttpURLConnection
        return try {
            c.requestMethod = "PUT"; c.doOutput = true
            c.connectTimeout = 15000; c.readTimeout = 30000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("message", "카호스 화면 기록 ${path.substringAfterLast('/')}")
                .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            when (val code = c.responseCode) {
                200, 201 -> null
                422 -> null   // 같은 이름이 이미 있음 = 이미 올라감
                401 -> "토큰이 틀렸거나 만료됨"
                403, 404 -> "저장소($repo)에 쓸 권한이 없음 (토큰의 Contents 쓰기 권한·저장소 이름 확인)"
                else -> "GitHub 응답 $code"
            }
        } catch (e: Exception) { "인터넷 연결 안 됨 (${e.message})" }
        finally { c.disconnect() }
    }

    /** '성열카 차번호 인식'에 화면 기록 모드 켜기/끄기 알림 */
    fun setRecording(ctx: Context, on: Boolean) {
        val p = Prefs(ctx)
        p.diagRecord = on
        ctx.sendBroadcast(Intent("kr.sy.announcer.reader.RECORD").setPackage(AccessKeeper.READER_PKG)
            .putExtra("on", on).putExtra("pkg", PlateService.get(ctx).carhosPkg ?: p.targetPkg.orEmpty()),
            "kr.sy.announcer.permission.CALL")
    }
}
