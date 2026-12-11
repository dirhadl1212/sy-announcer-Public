package kr.sy.announcer.caller

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 사진 문자 발송 결과를 받아 안내방송(성열카 매니저) 앱에 알려 줌 */
class MmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        report(context, resultCode == Activity.RESULT_OK,
            intent.getIntExtra("part", 1), intent.getIntExtra("total", 1), resultCode)
    }

    companion object {
        fun report(ctx: Context, ok: Boolean, part: Int, total: Int, code: Int) {
            ctx.sendBroadcast(
                Intent("kr.sy.announcer.MMS_RESULT").setPackage("kr.sy.announcer")
                    .putExtra("ok", ok).putExtra("part", part).putExtra("total", total).putExtra("code", code)
                    .putExtra("plate", "00가0000"),
                "kr.sy.announcer.permission.CALL"
            )
        }
    }
}
