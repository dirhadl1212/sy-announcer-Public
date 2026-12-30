package kr.sy.announcer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/** 방송 상태를 화면(플로팅 창, 설정 화면)에 알려 주는 통로 */
object Status {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<(String, Boolean) -> Unit>()
    @Volatile var last: String = ""
    @Volatile var speaking: Boolean = false

    fun add(l: (String, Boolean) -> Unit) = main.post { listeners.add(l); l(last, speaking) }
    fun remove(l: (String, Boolean) -> Unit) = main.post { listeners.remove(l) }
    fun post(msg: String, isSpeaking: Boolean) {
        last = msg
        speaking = isSpeaking
        main.post { listeners.toList().forEach { it(msg, isSpeaking) } }
    }
}

/**
 * 앱 전체에서 하나만 쓰는 방송기.
 * 태블릿 화면에서 누른 것과 PC에서 온 것을 한 줄로 세워 차례대로 방송한다.
 */
class Announcer private constructor(private val ctx: Context) : TextToSpeech.OnInitListener {

    companion object {
        @Volatile private var inst: Announcer? = null
        fun isPlaying() = inst?.let { it.playing || it.queue.isNotEmpty() } ?: false
        fun get(ctx: Context): Announcer =
            inst ?: synchronized(this) { inst ?: Announcer(ctx.applicationContext).also { inst = it } }
    }

    private data class Job(val kind: String, val plate: String, val from: String)

    private val prefs = Prefs(ctx)
    private val queue = LinkedBlockingQueue<Job>()
    private val media = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var failed = false
    @Volatile private var gen = 0
    @Volatile private var track: AudioTrack? = null
    @Volatile var voiceName: String = ""
        private set

    init {
        tts = TextToSpeech(ctx, this)
        Thread({ loop() }, "announcer").apply { isDaemon = true; start() }
    }

    override fun onInit(status: Int) {
        val t = tts
        if (status != TextToSpeech.SUCCESS || t == null) {
            failed = true
            Status.post("음성 엔진을 켜지 못했습니다. 설정에서 음성 엔진을 확인하세요.", false)
            return
        }
        t.language = Locale.KOREAN
        t.setAudioAttributes(media)
        pickBestVoice(t)
        ready = true
    }

    /** 설치된 한국어 음성 중 가장 품질 높은(자연스러운) 것 선택 */
    private fun pickBestVoice(t: TextToSpeech) {
        try {
            val best = t.voices
                ?.filter { it.locale.language == "ko" }
                ?.filter { !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                ?.sortedWith(compareBy({ it.isNetworkConnectionRequired }, { -it.quality }))
                ?.firstOrNull()
            if (best != null) {
                t.voice = best
                voiceName = best.name
            }
        } catch (_: Exception) {
        }
    }

    /** 음성 엔진을 설정에서 바꾼 뒤 다시 불러오기 */
    fun reloadEngine() {
        ready = false
        failed = false
        try { tts?.shutdown() } catch (_: Exception) {}
        tts = TextToSpeech(ctx, this)
    }

    fun enqueue(kind: String, plate: String, from: String = "태블릿") {
        queue.offer(Job(kind, plate, from))
    }

    fun stop() {
        gen++
        queue.clear()
        try { tts?.stop() } catch (_: Exception) {}
        try { player?.stop() } catch (_: Exception) {}
        playDone?.countDown()
        try { track?.stop() } catch (_: Exception) {}
        Status.post("방송을 멈췄습니다.", false)
    }

    @Volatile private var playing = false

    private fun loop() {
        while (true) {
            val job = try { queue.take() } catch (_: InterruptedException) { continue }
            val g = gen
            try {
                playing = true
                play(job, g)
            } catch (e: Exception) {
                Status.post("방송 중 오류가 났습니다: ${e.message}", false)
            } finally {
                playing = false
            }
        }
    }

    private fun label(kind: String) = if (kind == "done") "정비 완료 호출" else "작업장 호출"

    private fun play(job: Job, g: Int) {
        var waited = 0
        while (!ready && !failed && waited < 8000) { Thread.sleep(100); waited += 100 }
        if (!ready) {
            Status.post("음성 엔진이 준비되지 않았습니다.", false)
            return
        }
        val tpl = if (job.kind == "done") prefs.tplDone else prefs.tplCheck
        val text = tpl.replace("{차번호}", Plates.spoken(job.plate))
        val head = "${Plates.pretty(job.plate)} ${label(job.kind)}"
        Status.post("$head 방송 중… (${job.from})", true)

        if (prefs.chime) playChime(g)
        val times = prefs.repeat.coerceIn(1, 3)
        for (i in 0 until times) {
            if (g != gen) return
            speakBlocking(text)
            if (i < times - 1) sleepUnless(900, g)
        }
        if (g != gen) return
        val now = java.text.SimpleDateFormat("HH:mm", Locale.KOREA).format(java.util.Date())
        Status.post("$now  $head 방송함 (${job.from})", queue.isNotEmpty())
    }

    private fun sleepUnless(ms: Long, g: Int) {
        var left = ms
        while (left > 0 && g == gen) { Thread.sleep(50); left -= 50 }
    }

    /**
     * 음성을 파일로 만든 뒤 '이 앱'이 직접 재생.
     * (음성 엔진이 직접 말하면 소리가 음성 엔진 앱 소리로 잡혀서,
     *  삼성 '별도 앱 사운드'로 이 앱만 블루투스 스피커로 보내는 설정이 안 먹음)
     */
    private fun speakBlocking(text: String) {
        val t = tts ?: return
        val id = UUID.randomUUID().toString()
        val file = java.io.File(ctx.cacheDir, "announce.wav")
        val latch = CountDownLatch(1)
        var ok = false
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId == id) { ok = true; latch.countDown() } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { if (utteranceId == id) latch.countDown() }
            override fun onError(utteranceId: String?, errorCode: Int) { if (utteranceId == id) latch.countDown() }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { if (utteranceId == id) latch.countDown() }
        })
        t.setSpeechRate(prefs.rate)
        file.delete()
        t.synthesizeToFile(text, Bundle(), file, id)
        latch.await(30, TimeUnit.SECONDS)
        if (!ok || !file.exists() || file.length() < 1000) {
            // 파일로 만들기를 지원하지 않는 음성 엔진이면 예전처럼 직접 말하기
            val l2 = CountDownLatch(1)
            val id2 = UUID.randomUUID().toString()
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { if (utteranceId == id2) l2.countDown() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { if (utteranceId == id2) l2.countDown() }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { if (utteranceId == id2) l2.countDown() }
            })
            t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id2)
            l2.await(60, TimeUnit.SECONDS)
            return
        }
        val done = CountDownLatch(1)
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(media)
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener { done.countDown() }
            mp.setOnErrorListener { _, _, _ -> done.countDown(); true }
            mp.prepare()
            bluetoothOut()?.let { mp.setPreferredDevice(it) }
            player = mp
            playDone = done
            mp.start()
            done.await(60, TimeUnit.SECONDS)
        } catch (_: Exception) {
        } finally {
            player = null
            try { mp.release() } catch (_: Exception) {}
        }
    }

    @Volatile private var player: MediaPlayer? = null
    @Volatile private var playDone: CountDownLatch? = null

    /** 연결된 블루투스 스피커가 있으면 이 앱 소리는 그쪽으로 */
    private fun bluetoothOut(): AudioDeviceInfo? = try {
        ctx.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    } catch (_: Exception) { null }

    // ───────── 딩-동-댕-동 차임 (약 3.5초, 블루투스 스피커 깨우기 겸용) ─────────
    private val RATE = 44100
    private val chimePcm: ShortArray by lazy { buildChime() }

    private fun buildChime(): ShortArray {
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5)
        val step = 0.62
        val total = step * (notes.size - 1) + 2.4
        val n = (total * RATE).toInt()
        val buf = DoubleArray(n)
        val partials = arrayOf(1.0 to 1.0, 2.0 to 0.28, 3.0 to 0.08)
        notes.forEachIndexed { i, f ->
            val start = (i * step * RATE).toInt()
            val ring = if (i == notes.size - 1) 2.2 else 1.6
            for ((mul, vol) in partials) {
                val dur = ring / mul
                val k = ln(vol / 0.0001) / dur
                val len = (dur * RATE).toInt()
                for (s in 0 until len) {
                    val idx = start + s
                    if (idx >= n) break
                    val tt = s.toDouble() / RATE
                    val attack = if (tt < 0.015) tt / 0.015 else 1.0
                    buf[idx] += sin(2 * PI * f * mul * tt) * vol * attack * exp(-k * tt)
                }
            }
        }
        val gain = 0.32
        return ShortArray(n) { (buf[it] * gain * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort() }
    }

    private fun playChime(g: Int) {
        try {
            val pcm = chimePcm
            val tr = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            tr.write(pcm, 0, pcm.size)
            bluetoothOut()?.let { tr.setPreferredDevice(it) }
            track = tr
            tr.play()
            sleepUnless(3300, g)
            // 꼬리 울림이 끝난 뒤 정리
            Thread {
                Thread.sleep(1500)
                try { tr.stop() } catch (_: Exception) {}
                tr.release()
                if (track === tr) track = null
            }.start()
        } catch (_: Exception) {
        }
    }
}
