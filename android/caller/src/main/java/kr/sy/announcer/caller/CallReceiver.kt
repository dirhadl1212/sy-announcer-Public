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
import android.widget.Toast

/** 안내방송 앱이 보낸 번호로 바로 전화를 걸거나 완료 문자를 보낸다 */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sms = intent.action == "kr.sy.announcer.caller.SMS"
        val plate = intent.getStringExtra("plate").orEmpty().replace(" ", "")
        var phone = intent.getStringExtra("phone")?.filter(Char::isDigit).orEmpty()
        val perms = mutableListOf(if (sms) Manifest.permission.SEND_SMS else Manifest.permission.CALL_PHONE)
        if (phone.isEmpty()) perms.add(Manifest.permission.READ_CONTACTS)
        if (perms.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            // 권한이 아직 없으면 도우미 화면을 열어 허용하게 함
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (phone.isEmpty()) {
            // 화면에 번호가 없으면 휴대폰 연락처에서 차번호로 찾기
            phone = ContactLookup.find(context, plate) ?: run {
                Toast.makeText(context, "연락처에서 $plate 차량을 찾지 못했습니다.\n연락처 이름에 차번호를 넣어 두세요.", Toast.LENGTH_LONG).show()
                return
            }
        }
        if (phone.length !in 9..11 || !phone.startsWith("0")) return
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
