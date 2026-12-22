package kr.sy.announcer

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * '성열카 차번호 인식' 앱이 화면 글자를 넘겨 주는 입구.
 * 같은 서명(같은 사람이 만든 앱)만 부를 수 있음.
 */
class ScreenProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (ctx.checkCallingPermission("kr.sy.announcer.permission.CALL") != PackageManager.PERMISSION_GRANTED) return null
        val ps = PlateService.get(ctx)
        when (method) {
            "hello" -> ps.onReader(true)
            "bye" -> ps.onReader(false)
            "intake" -> Intakes.onProgress(ctx, arg.orEmpty())
            "dump" -> extras?.getByteArray("gz")?.let { Diag.save(ctx, arg.orEmpty().ifEmpty { "dump" }, it) }
            // 입고 중 전화번호를 안 찍은 차: 연락처 이름이 '차 이름+뒤4자리' 또는 차번호 전체로 확실히 맞을 때만 번호를 줌
            "lookup" -> {
                val plate = Plates.normalize(arg.orEmpty())
                if (plate.isEmpty()) return Bundle()
                val r = Contact.lookupBlocking(ctx, plate, extras?.getString("info").orEmpty(), needStrong = true)
                return Bundle().apply { if (r != null && r.strong && r.phone.isNotEmpty()) putString("phone", r.phone) }
            }
            // 입고 끝: 이 고객(차 이름 뒤4자리 + 전화번호)이 휴대폰 연락처에 없으면 저장 (있으면 그대로 둠)
            "intakeDone" -> {
                val plate = Plates.normalize(arg.orEmpty())
                val phone = extras?.getString("phone").orEmpty().filter(Char::isDigit)
                if (plate.isNotEmpty() && phone.isNotEmpty()) Contact.save(ctx, plate, phone, extras?.getString("info").orEmpty())
            }
            "screen" -> {
                val texts = extras?.getStringArrayList("texts") ?: arrayListOf()
                val sel = extras?.getBooleanArray("sel") ?: BooleanArray(texts.size)
                val box = extras?.getIntArray("specBox")?.takeIf { it.size >= 4 }
                val specLabels = extras?.getStringArrayList("specLabels")
                val specLabelBounds = extras?.getIntArray("specLabelBounds")
                ps.onScreen(arg.orEmpty(), texts, sel, box, specLabels, specLabelBounds)
            }
        }
        return Bundle()
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
