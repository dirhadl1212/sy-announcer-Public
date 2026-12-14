package kr.sy.announcer.caller

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.service.quicksettings.TileService
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * '못 받은 손님' 기록 — 바빠서 접수를 못 받고 돌려보낸 손님을 한 번 누를 때마다 시간을 남김.
 * 직원 채용 판단용 (하루 몇 대를 놓치는지).
 * 기록은 이 휴대폰 안에만 저장 (시간만 저장, 고객 정보 없음).
 */
object MissedLog {
    private const val PREF = "missed"
    private const val KEY = "times"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Long> =
        (prefs(ctx).getString(KEY, "") ?: "").split(',').mapNotNull { it.trim().toLongOrNull() }.sorted()

    private fun save(ctx: Context, list: List<Long>) {
        prefs(ctx).edit().putString(KEY, list.joinToString(",")).apply()
    }

    fun add(ctx: Context) {
        save(ctx, all(ctx) + System.currentTimeMillis())
        afterChange(ctx, true)
    }

    /** 오늘 마지막 기록 하나 지우기 (잘못 눌렀을 때) — 지웠으면 true */
    fun undo(ctx: Context): Boolean {
        val list = all(ctx)
        val last = list.lastOrNull()
        if (last == null || last < startOfDay(0)) {
            Toast.makeText(ctx, "오늘 지울 기록이 없어요", Toast.LENGTH_SHORT).show()
            return false
        }
        save(ctx, list.dropLast(1))
        afterChange(ctx, false)
        return true
    }

    /** daysAgo=0 → 오늘 0시 */
    fun startOfDay(daysAgo: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, -daysAgo)
    }.timeInMillis

    fun today(ctx: Context) = all(ctx).count { it >= startOfDay(0) }

    /** 오늘 포함 최근 n일 */
    fun lastDays(ctx: Context, n: Int) = all(ctx).count { it >= startOfDay(n - 1) }

    /** 첫 기록한 날부터 오늘까지 날 수 */
    fun trackedDays(ctx: Context): Int {
        val first = all(ctx).firstOrNull() ?: return 0
        return (((startOfDay(0) - first) / 86_400_000L).toInt() + 1).coerceAtLeast(1)
    }

    /** 날짜별 개수 (최근 순) */
    fun byDay(ctx: Context): List<Pair<String, Int>> {
        val f = SimpleDateFormat("M/d (E)", Locale.KOREA)
        val days = LinkedHashMap<String, Int>()
        for (t in all(ctx).reversed()) {
            val k = f.format(t)
            days[k] = (days[k] ?: 0) + 1
        }
        return days.toList()
    }

    /** 시간대별 개수 (9시, 10시 …) */
    fun byHour(ctx: Context): Map<Int, Int> {
        val c = Calendar.getInstance()
        val m = sortedMapOf<Int, Int>()
        for (t in all(ctx)) {
            c.timeInMillis = t
            val h = c.get(Calendar.HOUR_OF_DAY)
            m[h] = (m[h] ?: 0) + 1
        }
        return m
    }

    /** 카톡 등으로 보낼 요약 + 전체 기록 */
    fun report(ctx: Context): String {
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm (E)", Locale.KOREA)
        val sb = StringBuilder()
        val days = trackedDays(ctx)
        val total = all(ctx).size
        sb.append("[못 받은 손님 기록]\n")
        sb.append("오늘 ${today(ctx)}대 · 최근 7일 ${lastDays(ctx, 7)}대 · 전체 ${total}대 (${days}일간)\n")
        if (days > 0) sb.append("하루 평균 ${String.format(Locale.KOREA, "%.1f", total.toDouble() / days)}대 (쉬는 날 포함)\n")
        sb.append("\n날짜별\n")
        for ((d, n) in byDay(ctx)) sb.append("$d  ${n}대\n")
        sb.append("\n시간대별\n")
        for ((h, n) in byHour(ctx)) sb.append("${h}시  ${n}대\n")
        sb.append("\n전체 기록\n")
        for (t in all(ctx)) sb.append(f.format(t)).append('\n')
        return sb.toString()
    }

    private fun afterChange(ctx: Context, added: Boolean) {
        val n = today(ctx)
        Toast.makeText(ctx,
            if (added) "못 받은 손님 기록 ✓  오늘 ${n}대" else "마지막 기록을 지웠어요 · 오늘 ${n}대",
            Toast.LENGTH_SHORT).show()
        vibrate(ctx, if (added) 60L else 30L)
        refreshAll(ctx)
    }

    private fun vibrate(ctx: Context, ms: Long) {
        try {
            val v = ctx.getSystemService(Vibrator::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    /** 홈 화면 위젯·빠른 설정 버튼 숫자 갱신 */
    fun refreshAll(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, MissedWidget::class.java))
            if (ids.isNotEmpty()) MissedWidget.draw(ctx, mgr, ids)
        } catch (_: Exception) {}
        try {
            TileService.requestListeningState(ctx, ComponentName(ctx, MissedTile::class.java))
        } catch (_: Exception) {}
    }
}
