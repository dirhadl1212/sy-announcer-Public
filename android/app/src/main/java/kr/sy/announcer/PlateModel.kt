package kr.sy.announcer

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.channels.FileChannel

/**
 * 번호판 전용 인식기 (휴대폰 안에서, 한 번에 수 ms).
 * 모델: noahzhy/KR_LPR_TF (GPLv3, https://github.com/noahzhy/KR_LPR_TF) — 한국 번호판(한 줄·두 줄, 지역명 포함) 학습
 * 입력: 흑백 192x96 (왼쪽 위 맞춤, 남는 곳 검정), 0~1. 출력: 16칸 x 68글자 (0 = 빈칸), CTC
 */
object PlateModel {
    private const val W = 192; private const val H = 96
    @Volatile private var interp: Interpreter? = null
    private var labels: List<String> = emptyList()

    private fun load(ctx: Context): Interpreter? {
        interp?.let { return it }
        return try {
            val fd = ctx.assets.openFd("plate_lpr.tflite")
            val buf = FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            labels = ctx.assets.open("plate_lpr_labels.txt").bufferedReader(Charsets.UTF_8).readText().split("\n")
            Interpreter(buf, Interpreter.Options().setNumThreads(2)).also { interp = it }
        } catch (_: Throwable) { null }
    }

    /** 잘라 낸 번호판 사진 → (글자, 가장 낮은 글자 확신도 0~1). 못 하면 null */
    @Synchronized
    fun read(ctx: Context, plate: Bitmap): Pair<String, Float>? {
        val it = load(ctx) ?: return null
        val input = Array(1) { Array(H) { Array(W) { FloatArray(1) } } }
        val r = minOf(W.toFloat() / plate.width, H.toFloat() / plate.height)
        val sw = maxOf(1, (plate.width * r).toInt()); val sh = maxOf(1, (plate.height * r).toInt())
        val small = Bitmap.createScaledBitmap(plate, sw, sh, true)
        val px = IntArray(sw * sh); small.getPixels(px, 0, sw, 0, 0, sw, sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            val c = px[y * sw + x]
            input[0][y][x][0] = (0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)) / 255f
        }
        val out = Array(1) { Array(16) { FloatArray(68) } }
        return try { it.run(input, out); decode(out[0], labels) } catch (_: Throwable) { null }
    }

    /** CTC 풀기: 칸마다 가장 높은 글자, 같은 글자 이어지면 하나로, 0(빈칸) 빼기. 출력은 log 확률 */
    fun decode(p: Array<FloatArray>, labels: List<String>): Pair<String, Float> {
        val sb = StringBuilder(); var prev = -1; var conf = 1f
        for (row in p) {
            var k = 0; for (j in row.indices) if (row[j] > row[k]) k = j
            if (k != 0) conf = minOf(conf, kotlin.math.exp(row[k]))
            if (k != 0 && k != prev) sb.append(labels.getOrElse(k) { "" })
            prev = k
        }
        return sb.toString() to conf
    }
}
