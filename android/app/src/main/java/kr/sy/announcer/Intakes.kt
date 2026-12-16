package kr.sy.announcer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent

/** 카호스 입고 자동 등록 요청 (실제 누르기는 '성열카 차번호 인식' 앱이 카호스 앱에서) */
object Intakes {
    fun start(ctx: Context, plate: String, phone: String, km: String): String? {
        if (!AccessKeeper.isOn(ctx)) return "'성열카 차번호 인식' 접근성이 꺼져 있습니다. 성열카 매니저 첫 화면에서 켜 주세요."
        val pkg = PlateService.get(ctx).carhosPkg ?: return "이 휴대폰에서 카호스 앱을 찾지 못했습니다."
        ctx.sendBroadcast(Intent("kr.sy.announcer.reader.INTAKE").setPackage(AccessKeeper.READER_PKG)
            .putExtra("pkg", pkg).putExtra("plate", Plates.normalize(plate))
            .putExtra("phone", phone.filter(Char::isDigit)).putExtra("km", km.filter(Char::isDigit)),
            "kr.sy.announcer.permission.CALL")
        return null
    }

    fun onProgress(ctx: Context, msg: String) {
        Status.post(msg, false)
        // 끝났거나 멈췄을 때만 알림
        if (msg.startsWith("✓") || msg.contains("멈춤") || msg.contains("오류")) {
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel("intake", "카호스 입고", NotificationManager.IMPORTANCE_DEFAULT))
                nm.notify(77, Notification.Builder(ctx, "intake")
                    .setSmallIcon(if (msg.startsWith("✓")) android.R.drawable.ic_menu_save else android.R.drawable.stat_sys_warning)
                    .setContentTitle("카호스 입고").setContentText(msg)
                    .setStyle(Notification.BigTextStyle().bigText(msg)).setAutoCancel(true).build())
            } catch (_: Exception) {}
        }
    }
}
