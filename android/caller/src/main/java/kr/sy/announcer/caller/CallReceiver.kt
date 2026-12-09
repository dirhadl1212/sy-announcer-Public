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
        if (intent.action == "kr.sy.announcer.caller.SAVE") return saveContact(context, intent)
        if (intent.action == "kr.sy.announcer.caller.LOOKUP") return lookup(context, intent)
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
            phone = ContactLookup.find(context, plate, intent.getStringExtra("info").orEmpty()) ?: run {
                val n = CarName.contactName(intent.getStringExtra("info").orEmpty(), plate) ?: plate
                Toast.makeText(context, "연락처에서 $n 을(를) 찾지 못했습니다.", Toast.LENGTH_LONG).show()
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

    /** 카호스에서 본 고객을 연락처에 자동 저장 (권한이 없으면 조용히 넘어감 — 화면을 갑자기 띄우지 않음) */
    private fun saveContact(context: Context, intent: Intent) {
        val plate = intent.getStringExtra("plate").orEmpty().replace(" ", "")
        val phone = intent.getStringExtra("phone")?.filter(Char::isDigit).orEmpty()
        if (plate.isEmpty() || phone.length !in 10..11 || !phone.startsWith("01")) return
        if (listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
                .any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return
        val pending = goAsync()
        Thread {
            try {
                val r = ContactSaver.save(context, plate, phone, intent.getStringExtra("info").orEmpty())
                val msg = when (r) {
                    is ContactSaver.Result.Saved -> "연락처 저장: ${r.name}"
                    is ContactSaver.Result.Exists -> "연락처에 이미 있는 번호라 저장 안 함 (${r.name})"
                    ContactSaver.Result.NoModel -> "화면에서 차 이름을 못 찾아 연락처 저장 안 함 ($plate)"
                    ContactSaver.Result.Failed -> "연락처 저장 실패 ($plate)"
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    /** 화면에 번호가 없는 차량: 연락처에서 찾아 안내방송 앱에 알려 줌 (플로팅 창에 번호 표시·카호스에 등록) */
    private fun lookup(context: Context, intent: Intent) {
        val plate = intent.getStringExtra("plate").orEmpty().replace(" ", "")
        if (plate.isEmpty() || context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return
        val pending = goAsync()
        Thread {
            try {
                val r = ContactLookup.findDetailed(context, plate, intent.getStringExtra("info").orEmpty())
                context.sendBroadcast(
                    Intent("kr.sy.announcer.FOUND").setPackage("kr.sy.announcer")
                        .putExtra("plate", plate).putExtra("phone", r?.phone ?: "").putExtra("strong", r?.strong == true)
                        .putExtra("name", r?.name ?: "")
                        .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                    "kr.sy.announcer.permission.CALL"
                )
            } finally {
                pending.finish()
            }
        }.start()
    }
}
