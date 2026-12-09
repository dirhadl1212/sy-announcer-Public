package kr.sy.announcer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 전화·문자 도우미가 연락처에서 찾은 번호를 알려 줌 */
class FoundReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val plate = Plates.normalize(intent.getStringExtra("plate").orEmpty())
        val phone = intent.getStringExtra("phone").orEmpty().filter(Char::isDigit)
        if (!Plates.isPlate(plate)) return
        if (intent.action == "kr.sy.announcer.SAVED") {
            Contact.onSaved(context.applicationContext, plate, phone,
                intent.getStringExtra("kind").orEmpty(), intent.getStringExtra("name").orEmpty())
            return
        }
        Contact.onFound(context.applicationContext, plate, phone, intent.getBooleanExtra("strong", false),
            intent.getStringExtra("name").orEmpty())
    }
}
