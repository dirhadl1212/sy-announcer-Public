package kr.sy.announcer

import android.content.Context
import java.io.File

/** 성열카 매니저로 직접 찍은 정비 사진·영상 (차번호별 보관, 문자 보내면 비움) */
object LocalPhotos {
    private const val KEEP_MS = 14L * 24 * 60 * 60 * 1000

    private fun root(ctx: Context) = File(ctx.filesDir, "shots").apply { mkdirs() }
    private fun key(plate: String) = Plates.normalize(plate).filter { it.isLetterOrDigit() }

    fun dir(ctx: Context, plate: String) = File(root(ctx), key(plate)).apply { mkdirs() }

    fun newFile(ctx: Context, plate: String) = File(dir(ctx, plate), "${System.currentTimeMillis()}.jpg")
    fun newVideo(ctx: Context, plate: String) = File(dir(ctx, plate), "${System.currentTimeMillis()}.mp4")

    fun isVideo(f: File) = f.name.endsWith(".mp4")

    /** "사진 3장·영상 1개" */
    fun describe(list: List<File>): String {
        val v = list.count(::isVideo); val p = list.size - v
        return listOfNotNull(if (p > 0 || v == 0) "사진 ${p}장" else null, if (v > 0) "영상 ${v}개" else null).joinToString("·")
    }

    fun list(ctx: Context, plate: String): List<File> {
        clean(ctx)
        val d = File(root(ctx), key(plate))
        return d.listFiles { f -> (f.name.endsWith(".jpg") || isVideo(f)) && f.length() > 0 }?.sortedBy { it.name } ?: emptyList()
    }

    fun count(ctx: Context, plate: String) = list(ctx, plate).size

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
