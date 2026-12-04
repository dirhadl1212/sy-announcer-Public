package kr.sy.announcer.caller

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager

/** 안내방송 앱이 보낸 번호로 바로 전화를 건다 */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val phone = intent.getStringExtra("phone")?.filter(Char::isDigit) ?: return
        if (phone.length !in 9..11 || !phone.startsWith("0")) return
        if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            // 권한이 아직 없으면 도우미 화면을 열어 허용하게 함
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val tm = context.getSystemService(TelecomManager::class.java)
        tm.placeCall(Uri.fromParts("tel", phone, null), Bundle())
    }
}
