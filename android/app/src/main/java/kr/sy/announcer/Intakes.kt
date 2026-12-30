package kr.sy.announcer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper

/** 카호스 입고 자동 등록 요청 (실제 누르기는 '성열카 차번호 인식' 앱이 카호스 앱에서) */
internal fun newIntakeCompleted(msg: String) =
    msg.startsWith("✓ ") && msg.contains(" 카호스 입고 등록 완료")

/** 카호스에서 촬영을 열었다면 카메라만 닫는다. 앱 전환은 매니저에서 직접 시작할 때만 허용한다. */
internal object IntakeHandoff {
    fun proceed(pkg: String, fromCarhos: Boolean, open: () -> Boolean): Boolean =
        pkg == CarhosVisibility.PACKAGE && (fromCarhos || open())

    fun failureNote(message: String): String =
        if (message.contains("등록 전 중단")) message.substringAfter(": ")
        else "지난 입고가 멈췄습니다. ${message.substringAfter(": ")}\n다시 등록하기 전에 카호스의 지금 정비에서 확인하세요."
}

object Intakes {
    @Volatile private var lastMsgAt = 0L
    /** 마지막으로 보낸 입고 정보 (카메라 칸에 적혀 있던 그대로) — 멈추면 카메라에 되살림 */
    @Volatile private var lastTyped: Triple<String, String, String>? = null
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var sendingUntil = 0L
    @Synchronized fun start(ctx: Context, plate: String, phone: String, km: String, fallback: String? = null, update: Boolean = false,
              asTyped: Triple<String, String, String>? = null, fromCarhos: Boolean = false): String? {
        val app = ctx.applicationContext
        if (android.os.SystemClock.elapsedRealtime() < sendingUntil) return "앞선 입고 요청을 확인하고 있습니다."
        if (km.isNotEmpty() && (km.toIntOrNull() ?: -1) !in 0..9999999) return "주행거리를 확인해 주세요."
        val code = AccessKeeper.readerCode(app)
        if (code == null || code < AccessKeeper.READER_VERSION) {
            notifyNow(app, "'성열카 차번호 인식' 앱을 업데이트해야 입고 등록이 됩니다. 눌러서 설치하세요.", true,
                Intent(Intent.ACTION_VIEW, Uri.parse(AccessKeeper.READER_URL)))
            return "'성열카 차번호 인식' 앱 업데이트가 필요합니다 (알림을 눌러 설치)."
        }
        if (!AccessKeeper.isOn(app)) return "'성열카 차번호 인식' 접근성이 꺼져 있습니다. 성열카 매니저 첫 화면에서 켜 주세요."
        val pkg = PlateService.get(app).carhosPkg ?: return "이 휴대폰에서 카호스 앱을 찾지 못했습니다."
        if (pkg != CarhosVisibility.PACKAGE) return "현재 카호스 버전은 자동입고 대상을 확인할 수 없습니다. 직접 접수해 주세요."
        val ready = IntakeHandoff.proceed(pkg, fromCarhos) {
            runCatching {
                val launch = app.packageManager.getLaunchIntentForPackage(pkg) ?: return@runCatching false
                launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
                ctx.startActivity(launch)
                true
            }.getOrDefault(false)
        }
        if (!ready) return "카호스의 지금 정비에서 플로팅 카메라를 열어 주세요."
        sendingUntil = android.os.SystemClock.elapsedRealtime() + 4000L
        val sentAt = System.currentTimeMillis()
        lastTyped = asTyped
        app.sendBroadcast(Intent("kr.sy.announcer.reader.INTAKE").setPackage(AccessKeeper.READER_PKG)
            .putExtra("pkg", pkg).putExtra("plate", Plates.normalize(plate))
            .putExtra("phone", phone.filter(Char::isDigit)).putExtra("km", km.filter(Char::isDigit))
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtra("fallback", fallback).putExtra("update", update),
            "kr.sy.announcer.permission.CALL")
        // 4초 안에 인식 앱이 아무 말이 없으면 알려 줌
        main.postDelayed({
            if (lastMsgAt < sentAt) onProgress(app, "카호스 입고 멈춤: '성열카 차번호 인식'이 응답하지 않습니다. 접근성을 껐다 켜 보세요.")
        }, 4000)
        return null
    }

    /** 카호스 입고를 방금(1분 반 안에) 하고 있었는지 — 그동안은 연락처 '저장 안 함' 같은 글로 입고 진행·멈춤 글을 덮지 않음 */
    fun recent() = System.currentTimeMillis() - lastMsgAt < 90_000

    fun onProgress(ctx: Context, msg: String) {
        lastMsgAt = System.currentTimeMillis()
        Status.post(msg, false)
        val failed = msg.contains("멈춤") || msg.contains("오류")
        val end = msg.startsWith("✓") || failed
        if (end) sendingUntil = 0L
        if (msg.startsWith("✓")) lastTyped = null
        if (newIntakeCompleted(msg)) PlateService.peek()?.onNewIntakeCompleted()
        val typed = lastTyped
        if (failed && typed != null) {
            // 찍어 둔 정보를 버리지 않음: 알림을 누르면 카메라가 그 정보 그대로 열려서 고쳐서 다시 누르면 됨
            CaptureActivity.restore(typed.first, typed.second, typed.third, IntakeHandoff.failureNote(msg))
            notifyNow(ctx, "$msg\n(눌러서 입력값 확인)", true, CaptureActivity.openIntent(ctx))
            return
        }
        notifyNow(ctx, msg, end, null)
    }

    /** 진행 상황을 알림 한 칸에 계속 바꿔 보여 줌 (끝나면 소리) */
    private fun notifyNow(ctx: Context, msg: String, end: Boolean, tap: Intent?) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("intake", "카호스 입고", NotificationManager.IMPORTANCE_DEFAULT))
            val b = Notification.Builder(ctx, "intake")
                .setSmallIcon(if (msg.startsWith("✓")) android.R.drawable.ic_menu_save else android.R.drawable.ic_popup_sync)
                .setContentTitle("카호스 입고").setContentText(msg)
                .setStyle(Notification.BigTextStyle().bigText(msg))
                .setOnlyAlertOnce(!end).setAutoCancel(true)
            if (tap != null) b.setContentIntent(PendingIntent.getActivity(ctx, 78, tap.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            nm.notify(77, b.build())
        } catch (_: Exception) {}
    }
}
