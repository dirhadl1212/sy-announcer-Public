package kr.sy.announcer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.app.Notification
import java.util.concurrent.ConcurrentHashMap

/** 연결 코드 맞추기 공격 막기: 5번 틀리면 그 기기 1시간 차단 + 휴대폰 알림 */
object Guard {
    private const val MAX_FAIL = 5
    private const val BLOCK_MS = 60 * 60 * 1000L

    private class Rec(var fails: Int = 0, var first: Long = 0, var until: Long = 0)
    private val recs = ConcurrentHashMap<String, Rec>()

    /** 인터넷 도메인 이름으로 온 요청은 거절 (숫자 주소, localhost, .local 만 허용) */
    fun hostOk(host: String): Boolean {
        if (host.isEmpty()) return true
        val h = if (host.startsWith("[")) host.substringBefore("]").drop(1) else host.substringBeforeLast(':', host)
        if (h.equals("localhost", true) || h.endsWith(".local", true)) return true
        if (h.contains(':')) return true // IPv6
        return h.split('.').let { p -> p.size == 4 && p.all { it.toIntOrNull() in 0..255 } }
    }

    fun blocked(ip: String): Boolean {
        val r = recs[ip] ?: return false
        if (r.until == 0L) return false
        if (System.currentTimeMillis() < r.until) return true
        recs.remove(ip); return false
    }

    /** 틀림 기록. 차단됐으면 true */
    fun fail(ctx: Context, ip: String): Boolean {
        val now = System.currentTimeMillis()
        val r = recs.getOrPut(ip) { Rec() }
        synchronized(r) {
            if (now - r.first > BLOCK_MS) { r.fails = 0; r.first = now }
            r.fails++
            if (r.fails == 1) alert(ctx, "연결 코드가 틀린 접속 시도가 있었습니다 (기기 주소 $ip). 우리 기기가 아니라면 와이파이 비밀번호를 바꾸세요.")
            if (r.fails >= MAX_FAIL) {
                r.until = now + BLOCK_MS
                alert(ctx, "⚠ 연결 코드를 ${MAX_FAIL}번 틀린 기기(주소 $ip)를 1시간 동안 차단했습니다. 우리 기기가 아니라면 와이파이 비밀번호를 바꾸세요.")
                return true
            }
        }
        return false
    }

    fun ok(ip: String) { recs[ip]?.let { if (it.until == 0L) recs.remove(ip) } }

    /** 사장님이 태블릿 앱을 직접 열면 차단 풀림 (내 기기가 실수로 막혔을 때) */
    fun reset() = recs.clear()

    private fun alert(ctx: Context, msg: String) {
        notifyHere(ctx, msg)
        Contact.securityAlert(ctx, msg)
    }

    fun notifyHere(ctx: Context, msg: String) {
        try {
            Status.post(msg, false)
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("security", "보안 알림", NotificationManager.IMPORTANCE_HIGH))
            nm.notify(msg.hashCode(), Notification.Builder(ctx, "security")
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("성열카 매니저 보안 알림")
                .setContentText(msg).setStyle(Notification.BigTextStyle().bigText(msg))
                .setAutoCancel(true).build())
        } catch (_: Exception) {}
    }
}
