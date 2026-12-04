package kr.sy.announcer.caller

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.SmsManager

/** 안내방송 앱이 보낸 번호로 바로 전화를 걸거나 완료 문자를 보낸다 */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val phone = intent.getStringExtra("phone")?.filter(Char::isDigit) ?: return
        if (phone.length !in 9..11 || !phone.startsWith("0")) return
        val sms = intent.action == "kr.sy.announcer.caller.SMS"
        val perm = if (sms) Manifest.permission.SEND_SMS else Manifest.permission.CALL_PHONE
        if (context.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            // 권한이 아직 없으면 도우미 화면을 열어 허용하게 함
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (sms) {
            val text = intent.getStringExtra("text")?.trim().orEmpty()
            if (text.isEmpty()) return
            @Suppress("DEPRECATION")
            val sm = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sm.divideMessage(text)
            if (parts.size > 1) sm.sendMultipartTextMessage(phone, null, parts, null, null)
            else sm.sendTextMessage(phone, null, text, null, null)
        } else {
            context.getSystemService(TelecomManager::class.java)
                .placeCall(Uri.fromParts("tel", phone, null), Bundle())
        }
    }
}
