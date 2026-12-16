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
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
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
    private var busy = false
    private var started = false
    private val reader by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    private val PLATE_HANGUL = "가나다라마거너더러머버서어저고노도로모보소오조구누두루무부수우주아바사자배하허호육해공국합"

    /** 번호판 일부 (예: '가 3456', '12가') — 반만 읽힌 번호판을 주행거리로 착각하지 않게 */
    private val partialPlate by lazy { Regex("[$PLATE_HANGUL]\\s?\\d{4}(?!\\d)|(?<!\\d)\\d{2,3}\\s?[$PLATE_HANGUL](?![가-힣])") }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    /** 정비 사진을 붙일 차 = 플로팅 창에 잡힌 차 */
    /** 정비 사진·보내기 대상: 이번에 번호판을 찍었으면 그 차, 아니면 플로팅 창의 차 */
    private fun target(): String? = Plates.normalize(plateEdit.text.toString()).takeIf { Plates.isPlate(it) } ?: repairPlate()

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
            text = "정비 사진은 그냥 찍으면 됩니다.\n입고: 번호판·계기판·전화번호를 순서 상관없이 찍고 '카호스 등록하기'. 번호판 없이 찍으면 플로팅 창의 차에 추가됩니다."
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
        intakeBox.addView(reg, LinearLayout.LayoutParams(-1, dp(46f)).apply { topMargin = dp(4f) })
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
                val p = target() ?: return@setOnClickListener
                if (LocalPhotos.deleteLast(this@CaptureActivity, p)) toast("마지막 정비 사진을 지웠습니다")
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
            setOnClickListener { shoot() }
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
                v.performClick()
            }
            true
        }

        setContentView(root)
        if (System.currentTimeMillis() - keepAt < 30 * 60_000L && (keepPlate + keepPhone + keepKm).isNotEmpty()) {
            plateEdit.setText(keepPlate); phoneEdit.setText(keepPhone); kmEdit.setText(keepKm)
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
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, ic)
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
        take(ic, tmp) { ok ->
            if (!ok) { busy = false; tmp.delete(); return@take }
            try {
                reader.process(InputImage.fromFilePath(this, Uri.fromFile(tmp)))
                    .addOnSuccessListener { t -> sort(tmp, t.text); busy = false }
                    .addOnFailureListener { sort(tmp, ""); busy = false }
            } catch (_: Exception) { sort(tmp, ""); busy = false }
        }
    }

    private fun sort(tmp: File, text: String) {
        val got = ArrayList<String>()
        val phone = findPhone(text)
        // 번호판 글자로 쓰이는 한글만 (전화번호·글자 섞인 것을 차번호로 잘못 읽지 않게)
        val plate = Plates.find(text).map(Plates::normalize).firstOrNull { p ->
            Plates.isPlate(p) && p.dropLast(4).lastOrNull()?.let { it in PLATE_HANGUL } == true &&
                (phone == null || !phone.contains(p.filter(Char::isDigit).takeLast(4)))
        }
        // 아직 어느 차인지 모르고(번호판·플로팅 창 둘 다 없음) 주행거리도 비었으면: 정비 사진일 리 없으니
        // 계기판 글자(km·ODO)가 안 읽혀도 큰 숫자를 주행거리로 봄 → 계기판을 먼저 찍어도 입고 진행
        val lenient = target() == null && kmEdit.text.isNullOrBlank() && !partialPlate.containsMatchIn(text)
        val km = if (plate == null && phone == null) odometer(text, lenient) else null
        if (plate != null) { plateEdit.setText(plate); got.add("차번호 ${Plates.pretty(plate)}") }
        if (phone != null) { phoneEdit.setText(Phones.pretty(phone)); got.add("전화 ${Phones.pretty(phone)}") }
        if (km != null) { kmEdit.setText(km); got.add("주행거리 ${km}km") }

        if (got.isNotEmpty()) {
            // 입고용 사진: 글자만 쓰고 지움
            tmp.delete()
            intakeBox.visibility = View.VISIBLE
            hintView.text = "입고 정보 읽음: ${got.joinToString(", ")}" + nextHint()
            regLabel()
            // 계기판을 가까이(줌) 찍은 다음 번호판을 그 줌 그대로 찍으면 번호판이 화면을 벗어나 못 읽음 → 줌·초점 원래대로
            resetZoom()
        } else if (Regex("(?i)\\bkm\\b|ODO|TRIP|r/min|rpm|x1000").containsMatchIn(text)) {
            // 계기판인데 숫자를 못 읽음: 정비 사진으로 저장하지 않음 (계기판 사진은 고객에게 안 보냄)
            tmp.delete()
            intakeBox.visibility = View.VISIBLE
            hintView.text = "계기판 주행거리를 못 읽었습니다. 숫자 부분을 가까이(줌) 찍거나 칸을 눌러 넣어 주세요."
        } else if (intakeBox.visibility == View.VISIBLE && Plates.isPlate(Plates.normalize(plateEdit.text.toString())).not() &&
            partialPlate.containsMatchIn(text)) {
            // 입고 중인데 번호판 일부만 읽힘: 정비 사진으로 넣지 않고 다시 찍게 함 (고객에게 번호판 사진이 나가지 않게)
            tmp.delete()
            resetZoom()
            hintView.text = "번호판을 다 못 읽었습니다. 줌을 원래대로 돌렸으니 번호판이 화면 가운데 오게 다시 찍어 주세요."
            return
        } else {
            // 정비 사진: 찍은 번호판의 차, 없으면 플로팅 창의 차에 저장
            val p = target()
            if (p == null) {
                // 아직 어느 차인지 모름: 버리지 않고 맡아 뒀다가 번호판을 찍거나 차번호를 넣으면 그 차로 옮김
                tmp.renameTo(File(pendingDir(), tmp.name)) || run { tmp.copyTo(File(pendingDir(), tmp.name), true); tmp.delete() }
                intakeBox.visibility = View.VISIBLE
                hintView.text = "번호판·계기판·전화번호 글자를 못 읽었습니다. 정비 사진이면 맡아 둡니다(${pending().size}장).\n" +
                    "다시 찍거나 위 칸에 직접 넣어도 됩니다. 찍는 순서는 상관없습니다."
                refresh()
                return
            }
            val dst = LocalPhotos.newFile(this, p)
            if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
            hintView.text = "정비 사진 저장 → ${Plates.pretty(p)}"
        }
        refresh()
    }

    /** 휴대폰 번호: 글자 인식이 헷갈리는 글자(O→0, l→1, S→5 …)를 고치고, 띄어쓰기·하이픈 무시하고 찾음 */
    private fun findPhone(text: String): String? {
        // 숫자 옆에 붙은 O·I·l 만 0·1로 고침 (그 밖의 글자는 그대로 → 엉뚱한 번호를 만들지 않음)
        fun fix(t: String) = t.replace(Regex("(?<=[0-9\\s-])[Oo](?=[0-9\\s-])|^[Oo](?=[0-9])"), "0")
            .replace(Regex("(?<=[0-9\\s-])[Il|](?=[0-9\\s-])"), "1")
        val re = Regex("01[016789]\\d{7,8}")
        val found = ArrayList<String>()
        for (line in text.lines()) {
            // 숫자 사이의 띄어쓰기·하이픈·점은 무시 (한 줄 안에서만)
            val compact = fix(line).replace(Regex("(?<=[0-9])[\\s\\-.·]+(?=[0-9])"), "")
            re.findAll(compact).forEach { m ->
                val d = m.value
                // 진짜 숫자가 충분히 있어야 함 (사진 속 무늬를 번호로 읽지 않게)
                if (line.count(Char::isDigit) < 9) return@forEach
                // 010-XXXX-XXXX: 11자리, 가운데 첫 숫자는 2~9
                val ok = if (d.startsWith("010")) d.length == 11 && d[3] in '2'..'9' else d.length in 10..11 && d[3] != '0'
                if (ok) found.add(d)
            }
        }
        return found.firstOrNull { it.startsWith("010") } ?: found.firstOrNull()
    }

    /** 차번호·전화번호·주행거리가 다 모이면 바로 카호스 입고 등록 */

    /** 계기판 주행거리: 'km'·'ODO' 가 보이는 사진에서만 (정비 사진 속 부품 번호를 잘못 읽지 않게) */
    private fun odometer(text: String, lenient: Boolean = false): String? {
        // 계기판 숫자 글꼴(7세그먼트)은 글자로 잘못 읽히기 쉬움: B→8, S·$→5, O·D→0, Z→2, A→4, T→7 …
        fun fix(t: String) = t.map { c -> when (c) {
            'O', 'o', 'D', 'Q', '〇' -> '0'; 'I', 'l', '|', '!', 'i' -> '1'; 'Z', 'z' -> '2'
            'A', 'Y' -> '4'; 'S', 's', '$' -> '5'; 'G', 'b' -> '6'; 'T' -> '7'; 'B' -> '8'; 'g', 'q' -> '9'
            else -> c } }.joinToString("")
        val unit = Regex("\\s*(?:km|KM|Km|kM|㎞)")
        val cands = ArrayList<Long>()
        // 주행가능거리(남은 연료로 갈 수 있는 거리, 예: '주행가능거리 671 km')는 총 주행거리가 아님 → 뺌
        val range = Regex("가능|잔여|남은|DTE|RANGE|Range|range")
        val lines = text.lines()
        for ((idx, src) in (lines + text.replace("\n", " ")).withIndex()) {
            val prev = if (idx in 1 until lines.size) lines[idx - 1] else ""
            // 'km' 앞의 숫자 (띄어 읽힌 숫자 87 472 도 붙여서). 소수점 있는 건 구간거리(55.3 km)라 뺌
            val line = src.replace(Regex("[Kk][Mm]|㎞"), "km") // km 글자는 고치지 않게 먼저 표시
            val fixed = fix(line.replace("km", "\u0000")).replace("\u0000", "km")
            Regex("([0-9][0-9 ,.]{1,10}[0-9])").findAll(fixed).forEach { m ->
                val after = fixed.substring(m.range.last + 1)
                if (!unit.matchesAt(after, 0) && !after.trimStart().startsWith("km")) return@forEach
                val raw = m.value.replace(" ", "")
                if (Regex("\\.\\d{1,2}$").containsMatchIn(raw)) return@forEach
                // 바로 앞 글(같은 줄 앞 14자, 또는 윗줄)이 '주행가능거리'면 남은 거리라 뺌
                val ctx = line.substring(maxOf(0, m.range.first - 14), m.range.first)
                if (range.containsMatchIn(ctx) || (line.substring(0, m.range.first).isBlank() && range.containsMatchIn(prev))) return@forEach
                raw.filter(Char::isDigit).toLongOrNull()?.takeIf { it in 1..2_000_000 }?.let { cands.add(it) }
            }
        }
        cands.maxOrNull()?.let { return it.toString() }
        if (!lenient && !Regex("ODO|km|KM|㎞|주행").containsMatchIn(text)) return null
        // km 옆 숫자를 못 찾았을 때: 4~7자리 정수 중 가장 큰 것 (x1000 r/min 같은 눈금 글자는 뺌)
        return Regex("(?<![\\d.:xX×])(\\d{1,3}(?:,\\d{3})+|\\d{4,7})(?![\\d:]|\\.\\d|\\s*r/?min|\\s*rpm)")
            .findAll(fix(text)).map { it.groupValues[1].filter(Char::isDigit) }.mapNotNull { it.toLongOrNull() }
            .filter { it in 1000..2_000_000 && it % 1000 != 0L }.maxOrNull()?.toString()
    }

    /** 차번호를 모를 때 찍은 정비 사진 (30분 지나면 버림) */
    private fun pendingDir() = File(cacheDir, "pending").apply { mkdirs() }
    private fun pending(): List<File> {
        val old = System.currentTimeMillis() - 30 * 60_000L
        return pendingDir().listFiles()?.filter { f -> (f.lastModified() >= old).also { if (!it) f.delete() } }
            ?.sortedBy { it.name }.orEmpty()
    }

    /** 차번호가 정해지면 맡아 둔 정비 사진을 그 차로 옮김 */
    private fun flushPending() {
        val p = target() ?: return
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

    /** 버튼에 무엇을 할지 보여 줌: 플로팅 창 차에 추가 / 새 차 입고 */
    private fun regLabel() {
        val typed = Plates.normalize(plateEdit.text.toString())
        val floating = repairPlate()
        reg.text = if (floating != null && (typed.isEmpty() || typed == floating)) "${Plates.pretty(floating)} 에 추가 등록"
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

    // ───────── 정비 사진 보내기 ─────────

    private fun sendNow() {
        val p = target() ?: return toast("차번호가 없습니다 (번호판을 찍거나 카호스에서 차를 열어 주세요)")
        if (LocalPhotos.count(this, p) == 0) return toast("${Plates.pretty(p)} 정비 사진이 없습니다")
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
        if (!started) { keepPlate = plateEdit.text.toString(); keepPhone = phoneEdit.text.toString(); keepKm = kmEdit.text.toString(); keepAt = System.currentTimeMillis() }
        else { keepPlate = ""; keepPhone = ""; keepKm = ""; keepAt = 0 }
    }

    private fun refresh() {
        val p = target()
        repairView.text = if (p == null) "정비 사진: 번호판을 찍으면 그 차에 저장" + pending().size.let { if (it > 0) " (맡아 둔 사진 ${it}장)" else "" }
            else "정비 사진 → ${Plates.pretty(p)}  (${LocalPhotos.count(this, p)}장)"
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
