package kr.sy.announcer.caller

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** 홈 화면 위젯: 큰 '+1 못 받은 손님' 버튼 + 오늘 개수 + 취소 */
class MissedWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        draw(ctx, mgr, ids)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ADD -> MissedLog.add(ctx)
            ACTION_UNDO -> MissedLog.undo(ctx)
            // 날짜가 바뀌면 '오늘' 숫자를 0으로
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> MissedLog.refreshAll(ctx)
            else -> super.onReceive(ctx, intent)
        }
    }

    companion object {
        const val ACTION_ADD = "kr.sy.announcer.caller.MISSED_ADD"
        const val ACTION_UNDO = "kr.sy.announcer.caller.MISSED_UNDO"

        private fun pi(ctx: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(ctx, code,
                Intent(ctx, MissedWidget::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        fun draw(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val today = MissedLog.today(ctx)
            val week = MissedLog.lastDays(ctx, 7)
            for (id in ids) {
                val v = RemoteViews(ctx.packageName, R.layout.widget_missed)
                v.setTextViewText(R.id.missed_count, "오늘 ${today}대 · 7일 ${week}대")
                v.setOnClickPendingIntent(R.id.missed_add, pi(ctx, ACTION_ADD, 1))
                v.setOnClickPendingIntent(R.id.missed_undo, pi(ctx, ACTION_UNDO, 2))
                v.setOnClickPendingIntent(R.id.missed_count, PendingIntent.getActivity(ctx, 3,
                    Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                mgr.updateAppWidget(id, v)
            }
        }
    }
}
