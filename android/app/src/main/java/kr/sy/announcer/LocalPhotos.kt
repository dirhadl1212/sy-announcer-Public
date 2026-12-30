package kr.sy.announcer

import android.content.Context
import java.io.File

/** 성열카 매니저로 직접 찍은 정비 사진 (차번호별 보관, 문자 보내면 비움) */
object LocalPhotos {
    private const val KEEP_MS = 14L * 24 * 60 * 60 * 1000

    private fun root(ctx: Context) = File(ctx.filesDir, "shots").apply { mkdirs() }
    private fun key(plate: String) = Plates.normalize(plate).filter { it.isLetterOrDigit() }

    fun dir(ctx: Context, plate: String) = File(root(ctx), key(plate)).apply { mkdirs() }

    fun newFile(ctx: Context, plate: String) = File(dir(ctx, plate), "${System.currentTimeMillis()}.jpg")

    fun list(ctx: Context, plate: String): List<File> {
        clean(ctx)
        val d = File(root(ctx), key(plate))
        return d.listFiles { f -> f.name.endsWith(".jpg") && f.length() > 0 }?.sortedBy { it.name } ?: emptyList()
    }

    fun count(ctx: Context, plate: String) = list(ctx, plate).size

    /** 이름으로 찾기 (그 차의 보관 사진 중에서만 — 다른 파일은 절대 안 내줌) */
    fun find(ctx: Context, plate: String, name: String): File? = list(ctx, plate).firstOrNull { it.name == name }

    /** 휴대폰이 받아 간 사진만 지움 (그사이 새로 찍은 사진은 남김) */
    fun remove(ctx: Context, plate: String, names: Collection<String>) {
        list(ctx, plate).filter { it.name in names }.forEach { it.delete() }
    }

    fun deleteLast(ctx: Context, plate: String): Boolean = list(ctx, plate).lastOrNull()?.delete() == true

    /** 문자로 보낸 사진은 지움 (다음에 또 안 나가게) */
    fun clear(ctx: Context, plate: String) {
        File(root(ctx), key(plate)).listFiles()?.forEach { it.delete() }
    }

    private fun clean(ctx: Context) {
        val now = System.currentTimeMillis()
        root(ctx).listFiles()?.forEach { d ->
            d.listFiles()?.forEach { if (now - it.lastModified() > KEEP_MS) it.delete() }
            if (d.isDirectory && d.list()?.isEmpty() == true) d.delete()
        }
    }
}
