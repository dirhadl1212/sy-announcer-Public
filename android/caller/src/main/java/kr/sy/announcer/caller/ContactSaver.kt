package kr.sy.announcer.caller

import android.content.ContentProviderOperation
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.PhoneLookup
import android.provider.ContactsContract.RawContacts

/**
 * 카호스에서 본 고객(차번호 + 휴대폰 번호)을 휴대폰 연락처에 자동 저장.
 * 구글 계정 연락처에 넣으므로 contacts.google.com 과 다른 기기에도 자동으로 동기화됨.
 *
 *  - 같은 번호에 '같은 차 이름' 연락처가 이미 있으면 건너뜀
 *  - 같은 번호라도 다른 차 이름(예: 코란도스포츠9411)뿐이면 새 차 이름으로 하나 더 저장 (한 사람이 차 여러 대)
 *  - 기존 연락처는 이름을 바꾸거나 지우지 않음
 *  - 없으면 사장님 방식 이름(K3 0474, 스파크1883 …)으로 새로 저장 → CarName
 *  - 화면에서 차 이름을 못 찾으면 저장하지 않음
 */
object ContactSaver {
    private const val GOOGLE = "com.google"
    private val lock = Any()

    sealed class Result {
        data class Exists(val name: String) : Result()
        data class Saved(val name: String, val account: String?) : Result()
        object NoModel : Result()
        object Failed : Result()
    }

    fun save(ctx: Context, plate: String, phone: String, snippet: String): Result = synchronized(lock) {
        val name = CarName.contactName(snippet, plate)
        if (name == null) {
            // 차 이름을 못 찾았어도 이 번호가 이미 연락처에 있으면 그걸로 됨 ('저장 안 함' 알림 안 띄움)
            val have = existingNames(ctx, phone)
            if (have.isNotEmpty()) return Result.Exists(have.first())
            return Result.NoModel
        }
        val want = name.replace(" ", "").lowercase()
        existingNames(ctx, phone).firstOrNull { it.replace(Regex("\\s"), "").lowercase().contains(want) }
            ?.let { return Result.Exists(it) }
        val account = googleAccount(ctx)
        val ops = arrayListOf(
            ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, account?.let { GOOGLE })
                .withValue(RawContacts.ACCOUNT_NAME, account)
                .build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, name)
                .build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                .withValue(Phone.NUMBER, pretty(phone))
                .withValue(Phone.TYPE, Phone.TYPE_MOBILE)
                .build(),
        )
        return try {
            ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            Result.Saved(name, account)
        } catch (_: Exception) {
            Result.Failed
        }
    }

    /** 같은 번호로 저장된 연락처 이름들 (하이픈 유무 상관없이) */
    private fun existingNames(ctx: Context, phone: String): List<String> {
        val out = ArrayList<String>()
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phone))
        ctx.contentResolver.query(uri, arrayOf(PhoneLookup.NUMBER, PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if ((c.getString(0) ?: "").filter(Char::isDigit) == phone) out.add(c.getString(1) ?: "")
            }
        }
        return out
    }

    /** 이미 구글 계정에 저장된 연락처가 쓰는 계정 (가장 많이 쓰는 것). 없으면 null = 휴대폰에만 저장 */
    private fun googleAccount(ctx: Context): String? {
        val count = HashMap<String, Int>()
        ctx.contentResolver.query(
            RawContacts.CONTENT_URI, arrayOf(RawContacts.ACCOUNT_NAME),
            "${RawContacts.ACCOUNT_TYPE}=? AND ${RawContacts.DELETED}=0", arrayOf(GOOGLE), null
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                count[n] = (count[n] ?: 0) + 1
            }
        }
        return count.maxByOrNull { it.value }?.key
    }

    private fun pretty(d: String): String = when {
        d.length == 11 -> "${d.substring(0, 3)}-${d.substring(3, 7)}-${d.substring(7)}"
        d.length == 10 -> "${d.substring(0, 3)}-${d.substring(3, 6)}-${d.substring(6)}"
        else -> d
    }
}
