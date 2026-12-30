package kr.sy.announcer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.SeekBar
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.io.File

/**
 * 카메라 하나로 다 함 — 찍을 때마다 글자를 읽어서 알아서 나눔
 *  - 번호판·전화번호·계기판(km) 사진 → 입고 정보로 읽고 사진은 바로 지움 (고객에게 절대 안 나감)
 *      세 가지가 다 모이면 카호스 입고 등록 자동 시작
 *  - 그 밖의 사진 → 정비 사진: 플로팅 창에 잡힌 차번호에 자동 저장 → '고객에게 보내기'로 사진 문자
 *  - '영상' 버튼 → 셔터로 녹화 시작/멈춤. 문자 한 통 크기 안에서 자동으로 멈춤 → 사진과 같이 고객에게 문자로
 */
class CaptureActivity : ComponentActivity() {
    companion object {
        // 카메라를 닫았다 다시 열어도 찍어 둔 입고 정보 유지 (30분, 등록하면 비움)
        private var keepPlate = ""; private var keepPhone = ""; private var keepKm = ""; private var keepAt = 0L
        /** 지난 입고가 멈췄을 때 카메라를 열면 보여 줄 말 */
        private var keepNote = ""

        /** 카호스 입고가 멈추면: 찍어 둔 입고 정보를 되살려 둠 → 카메라를 열면 그대로 있어서 고쳐서 다시 누르기만 하면 됨 */
        fun restore(plate: String, phone: String, km: String, note: String) {
            keepPlate = plate; keepPhone = phone; keepKm = km; keepNote = note; keepAt = System.currentTimeMillis()
        }

        fun openIntent(ctx: Context) = Intent(ctx, CaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        fun open(ctx: Context) {
            ctx.startActivity(openIntent(ctx))
        }
    }

    private lateinit var preview: PreviewView
    private lateinit var repairView: TextView
    private lateinit var shutter: Button
    private lateinit var flash: View
    private lateinit var intakeBox: LinearLayout
    private lateinit var plateEdit: EditText
    private lateinit var phoneEdit: EditText
    private lateinit var kmEdit: EditText
    private lateinit var hintView: TextView
    private var capture: ImageCapture? = null
    private lateinit var reg: Button
    private var camera: Camera? = null
    private lateinit var zoomBar: SeekBar
    private lateinit var videoBtn: Button
    /** 영상 모드 (셔터 = 녹화 시작/멈춤) */
    private var videoMode = false
    private var videoCap: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var recStart = 0L
    private var busy = false
    private var started = false
    private val reader by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    /** 정비 사진을 붙일 차 = 플로팅 창에 잡힌 차 */
    /** 정비 사진·보내기 대상: 이번에 번호판을 찍었으면 그 차, 아니면 플로팅 창의 차 */
    private fun target(): String? = Plates.normalize(plateEdit.text.toString()).takeIf { Plates.isPlate(it) }
        ?: if (holding()) null else repairPlate()

    /**
     * 번호판보다 계기판·전화번호를 먼저 찍음 = 새 차 입고 중일 수 있음 (사장님 규칙 2026-12-17)
     *  → 그동안 찍은 정비 사진은 플로팅 창 차에 넣지 않고 맡아 둠. 번호판을 찍으면 그 차로, '정보 수정'을 누르면 플로팅 차로
     */
    private fun holding() = !Plates.isPlate(Plates.normalize(plateEdit.text.toString())) &&
        (!phoneEdit.text.isNullOrBlank() || !kmEdit.text.isNullOrBlank())

    private fun repairPlate(): String? = try {
        PlateService.get(this).currentPlate?.let(Plates::normalize)?.takeIf { Plates.isPlate(it) }
    } catch (_: Exception) { null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        flash = View(this).apply { setBackgroundColor(Color.WHITE); alpha = 0f }
        root.addView(flash, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(28f), dp(14f), dp(8f)); setBackgroundColor(Color.parseColor("#AA000000"))
        }
        repairView = TextView(this).apply { setTextColor(Color.WHITE); textSize = 17f; setTypeface(typeface, Typeface.BOLD) }
        top.addView(repairView)
        hintView = TextView(this).apply {
            setTextColor(Color.parseColor("#FFE08A")); textSize = 13f; setPadding(0, dp(4f), 0, dp(2f))
            text = "정비 사진은 그냥 찍으면 됩니다.\n입고: 번호판·계기판·전화번호를 순서 상관없이 찍고 '카호스 등록하기'. 번호판을 찍으면 새 입고, 번호판 없이 버튼을 누르면 플로팅 창 차 정보 수정."
        }
        top.addView(hintView)

        // 입고 정보 칸 (번호판·전화·계기판을 읽으면 나타남)
        intakeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f)); background = round(Color.parseColor("#33FFFFFF"), 8f)
        }
        intakeBox.addView(TextView(this).apply { text = "🚗 입고 정보 — 다 찍은 뒤 아래 버튼을 누르세요 (틀리면 눌러서 고치기)"; setTextColor(Color.WHITE); textSize = 13f })
        plateEdit = field("차번호", InputType.TYPE_CLASS_TEXT)
        phoneEdit = field("고객 전화번호", InputType.TYPE_CLASS_PHONE)
        kmEdit = field("주행거리 (km)", InputType.TYPE_CLASS_NUMBER)
        // 칸마다 이름을 붙여 둠 (숫자만 보면 어느 칸인지 헷갈리지 않게)
        for ((label, ed) in listOf("차번호" to plateEdit, "전화번호" to phoneEdit, "주행거리" to kmEdit)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { text = label; setTextColor(Color.parseColor("#FFE08A")); textSize = 15f
                setTypeface(typeface, Typeface.BOLD) }, LinearLayout.LayoutParams(dp(78f), -2))
            ed.hint = "아직 못 읽음"
            row.addView(ed, LinearLayout.LayoutParams(0, -2, 1f))
            if (label == "주행거리") row.addView(TextView(this).apply { text = "km"; setTextColor(Color.WHITE); textSize = 15f })
            intakeBox.addView(row)
        }
        reg = Button(this).apply {
            text = "카호스 등록하기"; textSize = 15f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            setTypeface(typeface, Typeface.BOLD); background = round(Color.parseColor("#5F3DC4"), 10f)
            setOnClickListener { registerIntake() }
        }
        val clear = Button(this).apply {
            text = "모두\n지우기"; textSize = 12f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            background = round(Color.parseColor("#5B6773"), 10f)
            setOnClickListener { clearAll() }
        }
        val regRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        regRow.addView(clear, LinearLayout.LayoutParams(dp(64f), dp(46f)).apply { rightMargin = dp(6f) })
        regRow.addView(reg, LinearLayout.LayoutParams(0, dp(46f), 1f))
        intakeBox.addView(regRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        top.addView(intakeBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f) })
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // 아래: [마지막 지우기] (셔터) [고객에게 보내기]
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(14f), dp(16f), dp(14f), dp(28f)); setBackgroundColor(Color.parseColor("#99000000"))
        }
        val undo = Button(this).apply {
            text = "마지막\n지우기"; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            background = round(Color.parseColor("#5B6773"), 10f)
            setOnClickListener {
                val p = target() ?: run {
                    pending().lastOrNull()?.let { it.delete(); toast("맡아 둔 마지막 사진을 지웠습니다") }
                    refresh(); return@setOnClickListener
                }
                if (recording == null && LocalPhotos.deleteLast(this@CaptureActivity, p)) toast("마지막 정비 사진(영상)을 지웠습니다")
                refresh()
            }
        }
        val send = Button(this).apply {
            text = "고객에게\n보내기"; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            setTypeface(typeface, Typeface.BOLD); background = round(Color.parseColor("#1F7A4D"), 10f)
            setOnClickListener { sendNow() }
        }
        shutter = Button(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(6f), Color.parseColor("#1F5FA8")) }
            stateListAnimator = null
            setOnClickListener { if (videoMode) toggleRecord() else shoot() }
        }
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.addView(undo, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        bottom.addView(shutter, LinearLayout.LayoutParams(dp(84f), dp(84f)).apply { leftMargin = dp(28f); rightMargin = dp(28f) })
        bottom.addView(send, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        // 줌: 아래 막대를 밀거나, 화면을 두 손가락으로 벌리기/오므리기. 화면을 톡 누르면 그곳에 초점
        val zoomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(6f), dp(18f), dp(6f)); setBackgroundColor(Color.parseColor("#66000000"))
        }
        videoBtn = Button(this).apply {
            text = "🎥 영상"; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            setTypeface(typeface, Typeface.BOLD); background = round(Color.parseColor("#5B6773"), 10f)
            setPadding(dp(8f), 0, dp(8f), 0)
            setOnClickListener { switchMode() }
        }
        zoomRow.addView(videoBtn, LinearLayout.LayoutParams(-2, dp(40f)).apply { rightMargin = dp(10f) })
        zoomRow.addView(TextView(this).apply { text = "－"; setTextColor(Color.WHITE); textSize = 20f })
        zoomBar = SeekBar(this).apply {
            max = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, user: Boolean) { if (user) camera?.cameraControl?.setLinearZoom(v / 100f) }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        zoomRow.addView(zoomBar, LinearLayout.LayoutParams(0, dp(40f), 1f))
        zoomRow.addView(TextView(this).apply { text = "＋"; setTextColor(Color.WHITE); textSize = 20f })
        val bottomCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bottomCol.addView(zoomRow)
        bottomCol.addView(bottom)
        root.addView(bottomCol, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val cam = camera ?: return true
                val z = cam.cameraInfo.zoomState.value ?: return true
                cam.cameraControl.setZoomRatio((z.zoomRatio * d.scaleFactor).coerceIn(z.minZoomRatio, z.maxZoomRatio))
                zoomBar.progress = (cam.cameraInfo.zoomState.value?.linearZoom ?: 0f).times(100).toInt()
                return true
            }
        })
        preview.setOnTouchListener { v, e ->
            pinch.onTouchEvent(e)
            if (e.action == MotionEvent.ACTION_UP && !pinch.isInProgress && e.eventTime - e.downTime < 250) {
                val pt = preview.meteringPointFactory.createPoint(e.x, e.y)
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(pt).build())
                tappedAt = System.currentTimeMillis()
                v.performClick()
            }
            true
        }

        setContentView(root)
        if (System.currentTimeMillis() - keepAt < 30 * 60_000L && (keepPlate + keepPhone + keepKm).isNotEmpty()) {
            plateEdit.setText(keepPlate); phoneEdit.setText(keepPhone); kmEdit.setText(keepKm)
            phoneFor = Plates.normalize(keepPlate); kmFor = phoneFor
            intakeBox.visibility = View.VISIBLE
            if (keepNote.isNotEmpty()) hintView.text = keepNote
            regLabel()
        }
        keepNote = ""
        // 플로팅 창에 차가 없으면 처음부터 칸을 보여 줌 (번호판을 못 읽어도 차번호를 손으로 넣고 입고할 수 있게)
        if (repairPlate() == null) { intakeBox.visibility = View.VISIBLE; regLabel() }
        // 차번호를 손으로 고치면 버튼 글자·정비 사진 대상도 바로 바뀜
        plateEdit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { regLabel(); flushPending(); refresh() }
        })
        refresh()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 5)
    }

    override fun onResume() { super.onResume(); if (::repairView.isInitialized) refresh() }

    private fun field(h: String, type: Int) = EditText(this).apply {
        hint = h; setHintTextColor(Color.LTGRAY); setTextColor(Color.WHITE); textSize = 18f; isSingleLine = true
        inputType = type; background = null; setPadding(0, dp(2f), 0, dp(2f))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 6) { switchMode(); return } // 마이크: 허용 안 해도 소리 없이 영상은 찍음
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
        else { toast("카메라 권한을 허용해야 사진을 찍을 수 있습니다"); finish() }
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            try {
                val provider = f.get()
                val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                val ic = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setTargetRotation(display?.rotation ?: 0)
                    .build()
                provider.unbindAll()
                if (videoMode) {
                    // 영상: 문자로 보낼 거라 작게 (480p 정도, 낮은 화질) — 문자 한 통 크기에서 자동으로 멈춤
                    val rec = Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                        .setTargetVideoEncodingBitRate(400_000)
                        .build()
                    val vc = VideoCapture.withOutput(rec)
                    camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, vc)
                    videoCap = vc; capture = null
                    return@addListener
                }
                videoCap = null
                // 비추는 동안 화면을 계속 읽어 둠 (셔터 때 합침). 이 휴대폰이 세 가지를 같이 못 쓰면 빼고 엶
                val ia = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                    .also { it.setAnalyzer(analyzeExec) { img -> analyze(img) } }
                camera = try { provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, ic, ia) }
                    catch (_: Exception) { provider.unbindAll(); provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, ic) }
                capture = ic
            } catch (e: Exception) { toast("카메라를 열지 못했습니다: ${e.message}") }
        }, ContextCompat.getMainExecutor(this))
    }

    // ───────── 찍기 → 글자 읽기 → 입고 정보 / 정비 사진 나누기 ─────────

    private fun shoot() {
        val ic = capture ?: return toast("카메라 준비 중입니다")
        if (busy) return
        busy = true
        val tmp = File(cacheDir, "shot_${System.currentTimeMillis()}.jpg")
        pressAt = System.currentTimeMillis()
        focusThen { take(ic, tmp) { ok ->
            shotAt = System.currentTimeMillis()
            if (!ok) { busy = false; tmp.delete(); return@take }
            try {
                reader.process(InputImage.fromFilePath(this, Uri.fromFile(tmp)))
                    .addOnSuccessListener { t -> secondLook(tmp, t) { text, kmAlt -> sort(tmp, text, kmAlt); busy = false } }
                    .addOnFailureListener { sort(tmp, ""); busy = false }
            } catch (_: Exception) { sort(tmp, ""); busy = false }
        } }
    }

    // ───────── 비추는 동안 읽기 (사장님 아이디어 2026-12-17) ─────────
    //  1초에 3번쯤 화면을 읽어 두고, 셔터를 누르면 직전 2.5초 동안 읽은 것과 찍은 사진을 합침 (ShotText.merge)
    private val analyzeExec = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val frames = java.util.concurrent.ConcurrentLinkedDeque<Pair<Long, ShotText.Shot>>()
    @Volatile private var frameBusy = false
    @Volatile private var lastFrame = 0L
    /** 셔터를 누른 때와 사진이 찍힌 때 */
    private var pressAt = 0L; private var shotAt = 0L

    private fun analyze(img: ImageProxy) {
        val now = System.currentTimeMillis()
        if (frameBusy || now - lastFrame < 300) { img.close(); return }
        frameBusy = true; lastFrame = now
        val bmp = try { img.toBitmap() } catch (_: Exception) { null }
        val rot = img.imageInfo.rotationDegrees
        img.close()
        if (bmp == null) { frameBusy = false; return }
        reader.process(InputImage.fromBitmap(bmp, rot))
            .addOnSuccessListener { t ->
                frames.addLast(now to ShotText.read(t.text, carKnown = true, kmFilled = false))
                while (frames.peekFirst()?.let { now - it.first > 4000 } == true) frames.pollFirst()
            }
            .addOnCompleteListener { frameBusy = false }
    }

    /** 셔터 직전 2.5초 ~ 찍힌 순간에 읽은 화면들 */
    private fun recentFrames(): List<ShotText.Shot> = frames.filter { it.first in (pressAt - 2500)..shotAt }.map { it.second }

    override fun onDestroy() { super.onDestroy(); analyzeExec.shutdown() }

    /** 전화번호·주행거리를 읽을 때 차번호 칸에 있던 번호 (다른 차 번호판을 찍으면 그 값만 지움) */
    private var phoneFor = ""; private var kmFor = ""

    /** 화면을 톡 눌러 초점을 맞춘 때 (그때는 가운데로 다시 맞추지 않음) */
    private var tappedAt = 0L

    /** 찍기 전에 화면 가운데에 초점을 맞춤 (첫 장이 흐려서 로고만 읽히는 것 방지). 최대 1.2초 기다림 */
    private fun focusThen(go: () -> Unit) {
        val cam = camera
        if (cam == null || System.currentTimeMillis() - tappedAt < 5000) return go()
        var done = false
        val once = { if (!done) { done = true; go() } }
        try {
            val pt = preview.meteringPointFactory.createPoint(preview.width / 2f, preview.height / 2f)
            val f = cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF)
                .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS).build())
            f.addListener({ once() }, ContextCompat.getMainExecutor(this))
            preview.postDelayed({ once() }, 1200)
        } catch (_: Exception) { once() }
    }

    /** 읽은 글자 앞부분 (못 읽었을 때 화면에 보여 줌 → 캡처해서 보내면 원인을 바로 앎) */
    private fun seen(text: String): String {
        val t = text.replace(Regex("\\s+"), " ").trim()
        return if (t.isEmpty()) "\n(사진에서 글자를 하나도 못 읽음 — 흔들렸거나 어두움)" else "\n읽은 글자: ${t.take(60)}"
    }

    /**
     * 한 번 더 보기: 번호판 한글이 빠졌거나(14 2951) 주행거리를 읽었으면, 그 줄만 잘라 크게 키워 다시 읽음
     * (작은 한글·계기판 숫자 1↔4 오인식 줄이기). 번호판을 찾으면 글에 덧붙이고, 주행거리가 다르게 읽히면 kmAlt 로 넘김
     */
    private fun secondLook(file: File, t: com.google.mlkit.vision.text.Text, done: (String, String?) -> Unit) {
        val text = t.text
        val first = ShotText.read(text, carKnown = target() != null, kmFilled = !kmEdit.text.isNullOrBlank())
        val lines = t.textBlocks.flatMap { it.lines }

        // 번호판: 숫자 4자리가 있는 짧은 줄 = 번호판 자리 → 그 부분만 잘라 번호판 전용 인식기로 (수 ms)
        // 아무것도 못 읽은 사진이라도 4자리 숫자가 있는 짧은 줄이 있으면 번호판일 수 있음
        //  (2026-12-24 399주 1781: 번호판을 크게 찍었는데 OCR이 못 읽어 앞 차 정비 사진으로 들어감)
        //  → 번호판 전용 인식기로 확인. 정비 사진을 번호판으로 잘못 보지 않게 더 높은 확신만 받음
        val blind = ShotText.kind(first) == ShotText.Kind.NONE
        val short4 = lines.filter { l -> l.text.length <= 14 && Regex("\\d{4}").containsMatchIn(l.text) }
        if (first.plateDigits != null || first.partialPlate || first.plate != null || first.glued != null || (blind && short4.isNotEmpty())) {
            val back = first.plate?.takeLast(4) ?: first.plateDigits?.second ?: first.glued?.second
            val cands = if (back == null && blind) short4.take(3).mapNotNull { it.boundingBox }
                else listOfNotNull(short4.firstOrNull { l -> back == null || l.text.contains(back) }?.boundingBox)
            val box = cands.firstOrNull()
            val plateNow = first.plate
            val need = if (blind) 0.8f else 0.6f
            Thread {
                // 자르는 범위에 따라 결과가 달라서 여러 번 해 보고 가장 확신하는 것 (한 번에 수 ms)
                //  (옆 여백, 위 여백, 아래 여백) — 위를 크게 자른 건 두 줄 번호판(위에 '서울 41')용
                val tries = listOf(Triple(0.03f, 0.1f, 0.1f), Triple(0.06f, 0.25f, 0.25f), Triple(0.03f, 0.6f, 0.1f), Triple(0.03f, 1.1f, 0.15f))
                val best = cands.flatMap { b -> tries.mapNotNull { (x, top, bot) ->
                    val c = cropUp(file, b, padX = (b.width() * x).toInt(), padTop = (b.height() * top).toInt(),
                        padBottom = (b.height() * bot).toInt(), maxScale = 1f) ?: return@mapNotNull null
                    val m = PlateModel.read(this, c) ?: return@mapNotNull null
                    ShotText.acceptModel(m.first, text)?.let { it to m.second }
                } }.maxByOrNull { it.second }?.takeIf { it.second >= need }
                // 노란 번호판(택배 '대구 80배 5855'): 판 전체로 다시 읽은 결과가 우선
                val yellow = if (box == null || blind) null else yellowLook(file, box, text, plateNow)
                val out = when {
                    yellow != null -> (if (plateNow != null) text.replace(Regex(Regex.escape(plateNow.takeLast(4))), "") else text).let { "$yellow\n$it" }
                    // OCR이 번호판을 다 읽었으면: 숫자가 같고 전용 인식기가 아주 확신할 때만 한글을 바로잡음
                    // (지역명만 더 읽었으면 보통 확신으로도 — 택배차 '대구 80배5855')
                    plateNow != null -> ShotText.modelFix(plateNow, best?.first, best?.second ?: 0f)?.let { fixed ->
                        text.replace(Regex(Regex.escape(plateNow.takeLast(4))), "").let { "$fixed\n$it" } } ?: text
                    best != null -> "${best.first}\n$text"
                    else -> text
                }
                runOnUiThread { done(out, null) }
            }.start()
            return
        }

        // 주행거리: 그 줄만 크게 키워 한 번 더 읽음 (1↔4 같은 오인식 확인)
        //  (노란색=확인 필요 값도: 계기판 글꼴 6을 5로 읽는 등 — 2026-12-21 69362 를 59352 로)
        // 숫자 모양 글자(I266 의 I)도 숫자로 보고 찾음
        fun digitsOf(t: String) = t.map { c -> when (c) { 'I', 'l', '|', '!' -> '1'; 'O', 'o', 'D' -> '0'; else -> c } }.filter(Char::isDigit).joinToString("")
        val line = if (first.km != null) lines.firstOrNull { l -> digitsOf(l.text).contains(first.km) } else null
        val box = line?.boundingBox
        val crop = box?.let { cropUp(file, it, padX = it.width() / 4 + 20, padTop = it.height() / 2 + 20, padBottom = it.height() / 2 + 20, maxScale = 4f) }
        if (crop == null) { done(text, null); return }
        reader.process(InputImage.fromBitmap(crop, 0))
            .addOnSuccessListener { t2 ->
                // 잘라 읽은 칸에 'ODO'·'km' 가 안 들어갈 수 있어, 그때는 같은 자릿수 숫자 덩어리
                val km2 = ShotText.odometer(t2.text)
                    ?: Regex("(?<![0-9.])\\d{4,7}(?![0-9.])").findAll(t2.text).map { it.value }.firstOrNull { it.length == first.km!!.length }
                done(text, km2?.takeIf { it != first.km && it.length == first.km!!.length })
            }
            .addOnFailureListener { done(text, null) }
    }

    /** 사진에서 그 칸(화면 기준 좌표)만 잘라 글자 높이가 충분하게 키움. 사진 회전(EXIF) 반영 */
    private fun cropUp(file: File, box: android.graphics.Rect, padX: Int, padTop: Int, padBottom: Int, maxScale: Float): android.graphics.Bitmap? {
        // 위아래·옆으로 여유를 두고 자름 (한글이 숫자 사이에 있어도 잘리지 않게)
        val part = decodeShown(file, android.graphics.Rect(box.left - padX, box.top - padTop, box.right + padX, box.bottom + padBottom))?.first ?: return null
        // 글자 줄 높이 약 200px 이 되게 (최대 4배)
        val lineH = maxOf(1, box.height())
        val k = (200f / lineH).coerceIn(minOf(1f, maxScale), maxScale)
        return if (k == 1f) part else android.graphics.Bitmap.createScaledBitmap(part, maxOf(1, (part.width * k).toInt()), maxOf(1, (part.height * k).toInt()), true)
    }

    /** 사진에서 화면 기준 좌표(회전 반영) 칸을 원래 크기로 잘라 옴 → (그림, 사진 밖을 뺀 실제 칸) */
    private fun decodeShown(file: File, want: android.graphics.Rect): Pair<android.graphics.Bitmap, android.graphics.Rect>? = try {
        val rot = when (android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0 }
        @Suppress("DEPRECATION")
        val dec = android.graphics.BitmapRegionDecoder.newInstance(file.path, false)!!
        val w = dec.width; val h = dec.height
        val sw = if (rot == 90 || rot == 270) h else w; val sh = if (rot == 90 || rot == 270) w else h
        val b = android.graphics.Rect(want)
        if (!b.intersect(0, 0, sw, sh)) { dec.recycle(); null } else {
            val raw = when (rot) {
                90 -> android.graphics.Rect(b.top, h - b.right, b.bottom, h - b.left)
                180 -> android.graphics.Rect(w - b.right, h - b.bottom, w - b.left, h - b.top)
                270 -> android.graphics.Rect(w - b.bottom, b.left, w - b.top, b.right)
                else -> android.graphics.Rect(b)
            }
            val part = dec.decodeRegion(raw, null); dec.recycle()
            val m = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
            android.graphics.Bitmap.createBitmap(part, 0, 0, part.width, part.height, m, true) to b
        }
    } catch (_: Exception) { null }

    /**
     * 노란 번호판(영업용·택배)이면 판 전체를 잘라 전용 인식기로 여러 번 읽음 → ShotText.yellowPick.
     * 노란 판이 아니면 null (일반 번호판은 예전 그대로)
     */
    private fun yellowLook(file: File, box: android.graphics.Rect, text: String, plateNow: String?): String? {
        // 판이 글자 줄보다 옆으로 꽤 넓을 수 있음 (왼쪽 지역명·나사)
        val (bmp, at) = decodeShown(file, android.graphics.Rect(box.left - box.width(), box.top - box.height() * 2,
            box.right + box.width(), box.bottom + box.height() * 2)) ?: return null
        val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val pb = PlateColor.yellowBounds(px, bmp.width, bmp.height, box.left - at.left, box.top - at.top,
            box.right - at.left, box.bottom - at.top) ?: return null
        val pw = pb[2] - pb[0]; val ph = pb[3] - pb[1]
        val results = PlateColor.PADS.mapNotNull { (x, y) ->
            val l = maxOf(0, (pb[0] - pw * x).toInt()); val t = maxOf(0, (pb[1] - ph * y).toInt())
            val r = minOf(bmp.width, (pb[2] + pw * x).toInt() + 1); val b = minOf(bmp.height, (pb[3] + ph * y).toInt() + 1)
            if (r - l < 8 || b - t < 4) null else PlateModel.read(this, android.graphics.Bitmap.createBitmap(bmp, l, t, r - l, b - t))
        }
        return ShotText.yellowPick(plateNow, text, results)
    }

    private fun sort(tmp: File, text: String, kmAlt: String? = null) {
        val got = ArrayList<String>()
        // 글자 나누기는 ShotText 한 곳에서 (테스트로 찍는 순서·사진 종류별 결과를 미리 확인)
        // 찍은 사진이 못 읽은 칸은 비추는 동안 2번 이상 똑같이 읽힌 값으로 채움 (사진이 읽은 값은 안 바꿈)
        val near = recentFrames(); frames.clear()
        val shot = ShotText.merge(ShotText.read(text, carKnown = target() != null, kmFilled = !kmEdit.text.isNullOrBlank()), near)
        val plate = shot.plate; val phone = shot.phone; val km = shot.km
        if (plate != null) {
            // 다른 차 번호판을 찍음 = 다른 차: 앞 차의 전화번호·주행거리가 섞이지 않게 비움
            // (번호판보다 먼저 찍은 계기판·전화번호는 차번호 칸이 비어 있을 때라 그대로 이 차에 씀)
            val before = Plates.normalize(plateEdit.text.toString())
            if (Plates.isPlate(before) && before != plate) {
                // 앞 차 번호판이 칸에 있을 때 읽은 값만 지움 (차번호 칸이 비었을 때 먼저 찍은 건 이 차 것)
                if (phone == null && phoneFor == before) phoneEdit.setText("")
                if (km == null && kmFor == before) kmEdit.setText("")
            }
            plateEdit.setText(plate); got.add("차번호 ${Plates.pretty(plate)}")
        }
        if (phone != null) { phoneFor = Plates.normalize(plateEdit.text.toString()); phoneEdit.setText(Phones.pretty(phone)); got.add("전화 ${Phones.pretty(phone)}") }
        if (km != null) kmFor = Plates.normalize(plateEdit.text.toString())
        if (km != null && kmAlt != null) {
            // 두 번 읽은 숫자가 다름 (예: 156564 / 456564): 크게 키워 읽은 쪽을 넣고 노란색으로 확인 요청
            kmEdit.setText(kmAlt)
            kmEdit.setTextColor(Color.parseColor("#FFD43B"))
            got.add("주행거리 ${kmAlt}km (${km}로도 읽힘 — 계기판 숫자와 같은지 확인)")
        } else if (km != null) {
            kmEdit.setText(km)
            // km 글자 옆에서 읽은 게 아니면 노란색 + '확인' 표시 (계기판 숫자와 같은지 봐 달라고)
            kmEdit.setTextColor(if (shot.kmSure) Color.WHITE else Color.parseColor("#FFD43B"))
            got.add(if (shot.kmSure) "주행거리 ${km}km" else "주행거리 ${km}km (계기판 숫자와 같은지 확인)")
        }

        val pd = shot.plateDigits
        if (got.isEmpty() && pd != null && !Plates.isPlate(Plates.normalize(plateEdit.text.toString()))) {
            // 번호판 숫자만 읽히고 한글이 빠짐: 숫자는 넣어 두고 한글 한 글자만 직접 넣게 (커서를 가운데에)
            tmp.delete()
            intakeBox.visibility = View.VISIBLE
            plateEdit.setText("${pd.first}${pd.second}")
            plateEdit.requestFocus()
            plateEdit.setSelection(pd.first.length)
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.showSoftInput(plateEdit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            hintView.text = "번호판 한글을 못 읽었습니다: ${pd.first} □ ${pd.second}\n가운데 한글 한 글자만 넣어 주세요 (커서 위치)." +
                if (pd.first.length == 3) "\n앞자리가 두 자리면 마지막 숫자(${pd.first.last()})는 한글을 숫자로 잘못 읽은 것이니 지우고 한글을 넣어 주세요." else ""
            resetZoom()
            refresh()
            return
        }

        if (got.isNotEmpty()) {
            // 입고용 사진: 글자만 쓰고 지움
            tmp.delete()
            intakeBox.visibility = View.VISIBLE
            hintView.text = "입고 정보 읽음: ${got.joinToString(", ")}" + nextHint()
            regLabel()
            // 계기판을 가까이(줌) 찍은 다음 번호판을 그 줌 그대로 찍으면 번호판이 화면을 벗어나 못 읽음 → 줌·초점 원래대로
            resetZoom()
        } else if (shot.dashboard) {
            // 계기판인데 숫자를 못 읽음: 정비 사진으로 저장하지 않음 (계기판 사진은 고객에게 안 보냄)
            tmp.delete()
            intakeBox.visibility = View.VISIBLE
            hintView.text = "계기판 주행거리를 못 읽었습니다. 숫자 부분을 가까이(줌) 찍거나 칸을 눌러 넣어 주세요." + seen(text)
        } else if (shot.plateLike) {
            // 번호판을 찍었는데 다 못 읽음 (일부만, 숫자가 붙어서 등): 정비 사진으로 넣지 않고 다시 찍게 함
            //  → 플로팅 창의 다른 차 정비 사진으로 들어가거나 고객에게 번호판 사진이 나가지 않게
            tmp.delete()
            intakeBox.visibility = View.VISIBLE
            resetZoom()
            hintView.text = "번호판을 다 못 읽었습니다. 줌을 원래대로 돌렸으니 번호판이 화면 가운데 오게 다시 찍어 주세요." + seen(text)
            return
        } else {
            // 정비 사진: 찍은 번호판의 차, 없으면 플로팅 창의 차에 저장
            val p = target()
            if (p == null) {
                // 아직 어느 차인지 모름: 버리지 않고 맡아 뒀다가 번호판을 찍거나 차번호를 넣으면 그 차로 옮김
                tmp.renameTo(File(pendingDir(), tmp.name)) || run { tmp.copyTo(File(pendingDir(), tmp.name), true); tmp.delete() }
                intakeBox.visibility = View.VISIBLE
                val fl = repairPlate()
                hintView.text = if (holding() && fl != null)
                    "정비 사진을 맡아 뒀습니다(${pending().size}장). 번호판을 찍으면 그 차로, '${Plates.pretty(fl)} 정보 수정'을 누르면 ${Plates.pretty(fl)} 로 들어갑니다."
                else "번호판·계기판·전화번호 글자를 못 읽었습니다. 정비 사진이면 맡아 둡니다(${pending().size}장).\n" +
                    "다시 찍거나 위 칸에 직접 넣어도 됩니다. 찍는 순서는 상관없습니다." + seen(text)
                refresh()
                return
            }
            val dst = LocalPhotos.newFile(this, p)
            if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
            hintView.text = "정비 사진 저장 → ${Plates.pretty(p)}" + if (intakeBox.visibility == View.VISIBLE) seen(text) else ""
        }
        refresh()
    }

    /** 차번호를 모를 때 찍은 정비 사진 (30분 지나면 버림) */
    private fun pendingDir() = File(cacheDir, "pending").apply { mkdirs() }
    private fun pending(): List<File> {
        val old = System.currentTimeMillis() - 30 * 60_000L
        return pendingDir().listFiles()?.filter { f -> (f.lastModified() >= old).also { if (!it) f.delete() } }
            ?.sortedBy { it.name }.orEmpty()
    }

    /** 차번호가 정해지면 맡아 둔 정비 사진을 그 차로 옮김 */
    private fun flushPending(to: String? = target()) {
        if (clearing) return
        val p = to ?: return
        val list = pending()
        if (list.isEmpty()) return
        for (f in list) { val dst = LocalPhotos.newFile(this, p); if (!f.renameTo(dst)) { f.copyTo(dst, true); f.delete() }; Thread.sleep(2) }
        toast("맡아 둔 정비 사진 ${list.size}장을 ${Plates.pretty(p)} 에 저장했습니다")
    }

    /** 아직 안 찍은 입고 정보 알려 주기 */
    private fun nextHint(): String {
        val left = listOfNotNull(
            "번호판".takeIf { !Plates.isPlate(Plates.normalize(plateEdit.text.toString())) },
            "전화번호".takeIf { phoneEdit.text.isNullOrBlank() },
            "계기판".takeIf { kmEdit.text.isNullOrBlank() })
        return if (left.isEmpty()) "\n다 읽었습니다. 아래 버튼을 누르세요." else "\n남은 것: ${left.joinToString("·")} (없으면 바로 버튼)"
    }

    /** 줌 1배, 초점 자동으로 되돌림 */
    private fun resetZoom() {
        camera?.cameraControl?.setLinearZoom(0f)
        camera?.cameraControl?.cancelFocusAndMetering()
        zoomBar.progress = 0
    }

    /** 입고 칸을 모두 비움 (앞 차 값이 남아 있을 때) */
    private var clearing = false

    private fun clearAll() {
        // 맡아 둔 정비 사진은 그대로 둠 (어느 차인지 모르니 플로팅 차로 옮기지 않음, 30분 지나면 버림)
        clearing = true
        plateEdit.setText(""); phoneEdit.setText(""); kmEdit.setText("")
        clearing = false
        kmEdit.setTextColor(Color.WHITE)
        keepPlate = ""; keepPhone = ""; keepKm = ""; keepAt = 0; keepNote = ""
        hintView.text = "입고 칸을 비웠습니다. 번호판·계기판·전화번호를 순서 상관없이 찍어 주세요."
        regLabel(); refresh()
    }

    /** 버튼에 무엇을 할지 보여 줌: 플로팅 창 차에 추가 / 새 차 입고 */
    private fun regLabel() {
        val typed = Plates.normalize(plateEdit.text.toString())
        val floating = repairPlate()
        reg.text = if (floating != null && (typed.isEmpty() || typed == floating)) "${Plates.pretty(floating)} 정보 수정"
            else if (Plates.isPlate(typed)) "${Plates.pretty(typed)} 새 차 입고 등록" else "카호스 등록하기"
    }

    private fun registerIntake() {
        val typed = Plates.normalize(plateEdit.text.toString())
        if (typed.isNotEmpty() && !Plates.isPlate(typed)) return toast("차번호를 확인해 주세요")
        val phone = phoneEdit.text.toString().filter(Char::isDigit)
        if (phone.isNotEmpty() && !Phones.isPhone(phone)) return toast("전화번호를 확인해 주세요")
        val km = kmEdit.text.toString().filter(Char::isDigit)
        // 차번호를 못 찍었으면: 전화번호로 카호스에서 찾고, 그래도 없으면 플로팅 창의 차
        val floating = repairPlate()
        if (typed.isEmpty() && phone.isEmpty() && floating == null) return toast("번호판을 찍거나 위 차번호 칸에 직접 넣어 주세요")
        // 찍은 차번호가 없거나 플로팅 창의 차와 같으면: 새 입고가 아니라 그 차 빈칸 채우기
        val update = floating != null && (typed.isEmpty() || typed == floating)
        // 번호판 없이 '정보 수정': 맡아 둔 정비 사진은 플로팅 차 것
        if (update) flushPending(floating)
        val err = Intakes.start(this, if (update) floating!! else typed, phone, km, floating, update,
            asTyped = Triple(plateEdit.text.toString(), phoneEdit.text.toString(), kmEdit.text.toString()))
        if (err != null) { hintView.text = err; return }
        started = true
        toast(when {
            update -> "${Plates.pretty(floating)} 카호스에 전화번호·주행거리를 채웁니다."
            typed.isNotEmpty() -> "${Plates.pretty(typed)} 카호스 입고 등록을 시작합니다."
            phone.isNotEmpty() -> "전화번호로 카호스에서 차를 찾아 입고 등록합니다."
            else -> "${Plates.pretty(floating)} (플로팅 창의 차) 카호스 입고 등록을 시작합니다."
        })
        finish()
    }

    // ───────── 영상 (2026-12-18) ─────────

    /** 사진 ↔ 영상 바꾸기 */
    private fun switchMode() {
        if (recording != null) return toast("녹화 중입니다. 셔터를 눌러 먼저 멈춰 주세요")
        if (!videoMode && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED && !askedMic) {
            askedMic = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 6); return
        }
        videoMode = !videoMode
        videoBtn.text = if (videoMode) "📷 사진" else "🎥 영상"
        videoBtn.background = round(Color.parseColor(if (videoMode) "#C92A2A" else "#5B6773"), 10f)
        shutterLook()
        hintView.text = if (videoMode) "영상 모드: 셔터를 누르면 녹화, 다시 누르면 멈춤. 문자로 보내야 해서 ${maxSec()}초쯤에서 자동으로 멈춥니다.\n번호판·계기판은 '📷 사진'으로 찍어 주세요."
            else "사진 모드로 돌아왔습니다."
        startCamera()
        refresh()
    }
    private var askedMic = false

    private fun shutterLook(rec: Boolean = recording != null) {
        shutter.background = GradientDrawable().apply {
            shape = if (rec) GradientDrawable.RECTANGLE else GradientDrawable.OVAL
            if (rec) cornerRadius = dp(18f).toFloat()
            setColor(if (videoMode) Color.parseColor("#E03131") else Color.WHITE)
            setStroke(dp(6f), if (videoMode) Color.WHITE else Color.parseColor("#1F5FA8"))
        }
    }

    /** 문자 한 통에 들어가는 영상 크기 (여유 두고) */
    private fun videoLimit(): Long = (PhotoMms.maxMessageSize(this) - 60_000).toLong()
    /** 대충 몇 초까지 찍히는지 (영상 400kbps + 소리) */
    private fun maxSec() = (videoLimit() / 62_000).coerceAtLeast(3)

    private fun toggleRecord() {
        recording?.let { it.stop(); return }
        val vc = videoCap ?: return toast("카메라 준비 중입니다")
        val p = target() ?: return toast("어느 차 영상인지 모릅니다. 먼저 '📷 사진'으로 번호판을 찍거나 플로팅 창에 차가 있어야 합니다")
        val tmp = File(cacheDir, "rec_${System.currentTimeMillis()}.mp4")
        val out = FileOutputOptions.Builder(tmp).setFileSizeLimit(videoLimit()).build()
        var prep = vc.output.prepareRecording(this, out)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) prep = prep.withAudioEnabled()
        recStart = System.currentTimeMillis()
        recording = prep.start(ContextCompat.getMainExecutor(this)) { e ->
            when (e) {
                is VideoRecordEvent.Start -> { shutterLook(true); tick() }
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    shutterLook(false)
                    val full = e.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                    val ok = (e.error == VideoRecordEvent.Finalize.ERROR_NONE || full) && tmp.length() > 0
                    if (ok && System.currentTimeMillis() - recStart >= 1000) {
                        val dst = LocalPhotos.newVideo(this, p)
                        if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
                        hintView.text = (if (full) "문자 한 통 크기가 다 차서 자동으로 멈췄습니다.\n" else "") +
                            "영상 저장 → ${Plates.pretty(p)} ('고객에게 보내기'로 사진과 같이 문자로 나갑니다)"
                    } else {
                        tmp.delete()
                        hintView.text = if (ok) "영상이 너무 짧아 버렸습니다. 다시 찍어 주세요." else "영상 저장 실패 (오류 ${e.error})"
                    }
                    refresh()
                }
                else -> {}
            }
        }
    }

    /** 녹화 중 위에 시간 보여 주기 */
    private fun tick() {
        if (recording == null) return
        val sec = (System.currentTimeMillis() - recStart) / 1000
        repairView.text = "● 녹화 중 ${sec}초 / 약 ${maxSec()}초 — 셔터를 누르면 멈춤"
        repairView.postDelayed({ tick() }, 500)
    }

    // ───────── 정비 사진 보내기 ─────────

    private fun sendNow() {
        val p = target() ?: return toast("차번호가 없습니다 (번호판을 찍거나 카호스에서 차를 열어 주세요)")
        if (recording != null) return toast("녹화 중입니다. 셔터를 눌러 먼저 멈춰 주세요")
        if (LocalPhotos.count(this, p) == 0) return toast("${Plates.pretty(p)} 정비 사진·영상이 없습니다")
        val ps = try { PlateService.get(this) } catch (_: Exception) { null }
        val ph = if (ps?.currentPlate?.let(Plates::normalize) == p) ps.currentPhone.orEmpty()
            else phoneEdit.text.toString().filter(Char::isDigit)
        Contact.photo(this, p, ph)
        toast("${Plates.pretty(p)} 정비 사진 문자를 보냅니다")
        finish()
    }

    // ───────── 공통 ─────────

    private fun take(ic: ImageCapture, file: File, done: (Boolean) -> Unit) {
        shutter.isEnabled = false
        flash.alpha = 0.7f; flash.animate().alpha(0f).setDuration(250).start()
        ic.targetRotation = display?.rotation ?: 0
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) { shutter.isEnabled = true; done(true) }
                override fun onError(e: ImageCaptureException) { shutter.isEnabled = true; toast("사진 저장 실패: ${e.message}"); done(false) }
            })
    }

    override fun onPause() {
        super.onPause()
        recording?.stop() // 화면을 벗어나면 녹화 멈춤 (찍은 데까지 저장)
        if (!started) { keepPlate = plateEdit.text.toString(); keepPhone = phoneEdit.text.toString(); keepKm = kmEdit.text.toString(); keepAt = System.currentTimeMillis() }
        else { keepPlate = ""; keepPhone = ""; keepKm = ""; keepAt = 0 }
    }

    private fun refresh() {
        val p = target()
        repairView.text = if (p == null) "정비 사진: 번호판을 찍으면 그 차에 저장" + pending().size.let { if (it > 0) " (맡아 둔 사진 ${it}장)" else "" }
            else "정비 사진 → ${Plates.pretty(p)}  (${LocalPhotos.describe(LocalPhotos.list(this, p))})"
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
