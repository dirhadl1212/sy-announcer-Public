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
        if (intent.action == "kr.sy.announcer.caller.MMS") return sendMms(context, intent)
        if (intent.action == "kr.sy.announcer.caller.SAVE") return saveContact(context, intent)
        if (intent.action == "kr.sy.announcer.caller.LOOKUP") return lookup(context, intent)
        if (intent.action == "kr.sy.announcer.caller.MISSED") {
            // 플로팅 창의 '못 받은 손님 +1' → 여기 저장하고 오늘 개수를 안내방송 앱에 알려 줌
            MissedLog.add(context)
            context.sendBroadcast(
                Intent("kr.sy.announcer.MISSED_COUNT").setPackage("kr.sy.announcer")
                    .putExtra("today", MissedLog.today(context))
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                "kr.sy.announcer.permission.CALL"
            )
            return
        }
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

    /** 안내방송 앱이 만든 사진 문자 파일을 그대로 발송 (결과는 MmsSentReceiver가 안내방송 앱에 알림) */
    private fun sendMms(context: Context, intent: Intent) {
        val uri = intent.getStringExtra("uri")?.let { Uri.parse(it) } ?: return
        val part = intent.getIntExtra("part", 1)
        val total = intent.getIntExtra("total", 1)
        if (context.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            MmsSentReceiver.report(context, false, part, total, -1)
            return
        }
        val sent = android.app.PendingIntent.getBroadcast(
            context, 7000 + part,
            Intent(context, MmsSentReceiver::class.java).putExtra("part", part).putExtra("total", total),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )
        try {
            @Suppress("DEPRECATION")
            val sm = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            sm.sendMultimediaMessage(context, uri, null, null, sent)
            MmsSentReceiver.accepted(context, part, total)
        } catch (e: Exception) {
            MmsSentReceiver.report(context, false, part, total, -2)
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
                val (kind, name) = when (r) {
                    is ContactSaver.Result.Saved -> "saved" to r.name
                    is ContactSaver.Result.Exists -> "exists" to r.name
                    ContactSaver.Result.NoModel -> "nomodel" to ""
                    ContactSaver.Result.Failed -> "failed" to ""
                }
                // 결과는 안내방송 앱이 알림·플로팅 창으로 보여 줌
                context.sendBroadcast(
                    Intent("kr.sy.announcer.SAVED").setPackage("kr.sy.announcer")
                        .putExtra("plate", plate).putExtra("phone", phone).putExtra("kind", kind).putExtra("name", name)
                        .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                    "kr.sy.announcer.permission.CALL"
                )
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
