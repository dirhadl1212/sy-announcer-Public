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
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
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
 * 카메라 화면 (두 가지)
 *  - 정비 사진: 셔터 한 번에 한 장씩 차번호별로 저장 → '고객에게 보내기'로 사진 문자
 *  - 입고 등록: 번호판·계기판·전화번호를 찍으면 글자를 읽어 칸에 채움 → '카호스 입고 등록'
 *    (입고용 사진은 글자만 읽고 바로 지움 — 고객에게 절대 안 나감)
 */
class CaptureActivity : ComponentActivity() {
    companion object {
        fun open(ctx: Context, plate: String?, intake: Boolean = false) {
            ctx.startActivity(Intent(ctx, CaptureActivity::class.java)
                .putExtra("plate", plate ?: "").putExtra("intake", intake)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }

    private lateinit var preview: PreviewView
    private lateinit var plateEdit: EditText
    private lateinit var countView: TextView
    private lateinit var shutter: Button
    private lateinit var flash: View
    private lateinit var repairBar: LinearLayout
    private lateinit var intakeBox: LinearLayout
    private lateinit var phoneEdit: EditText
    private lateinit var kmEdit: EditText
    private lateinit var hintView: TextView
    private lateinit var modeRepair: Button
    private lateinit var modeIntake: Button
    private var capture: ImageCapture? = null
    private var intake = false
    private var busy = false
    private val reader by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        flash = View(this).apply { setBackgroundColor(Color.WHITE); alpha = 0f }
        root.addView(flash, FrameLayout.LayoutParams(-1, -1))

        // ── 위: [정비 사진] [입고 등록] + 차번호 + 장수
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(28f), dp(14f), dp(8f)); setBackgroundColor(Color.parseColor("#AA000000"))
        }
        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modeRepair = modeButton("📷 정비 사진") { setMode(false) }
        modeIntake = modeButton("🚗 입고 등록") { setMode(true) }
        modes.addView(modeRepair, LinearLayout.LayoutParams(0, dp(42f), 1f).apply { rightMargin = dp(6f) })
        modes.addView(modeIntake, LinearLayout.LayoutParams(0, dp(42f), 1f))
        top.addView(modes)
        val plateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        plateEdit = EditText(this).apply {
            val p0 = intent.getStringExtra("plate").orEmpty()
            setText(if (Plates.isPlate(Plates.normalize(p0))) Plates.normalize(p0) else "")
            hint = "차번호"; setHintTextColor(Color.LTGRAY); setTextColor(Color.WHITE); textSize = 22f
            setTypeface(typeface, Typeface.BOLD); isSingleLine = true; background = null
            setOnFocusChangeListener { _, f -> if (!f) refreshCount() }
        }
        plateRow.addView(plateEdit, LinearLayout.LayoutParams(0, -2, 1f))
        countView = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f }
        plateRow.addView(countView)
        top.addView(plateRow)

        // 입고 등록 칸: 전화번호 / 주행거리 / 등록 버튼
        intakeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        phoneEdit = field("고객 전화번호", InputType.TYPE_CLASS_PHONE)
        kmEdit = field("주행거리 (km)", InputType.TYPE_CLASS_NUMBER)
        intakeBox.addView(phoneEdit)
        intakeBox.addView(kmEdit)
        hintView = TextView(this).apply { setTextColor(Color.parseColor("#FFE08A")); textSize = 13f; setPadding(0, dp(4f), 0, dp(4f)) }
        intakeBox.addView(hintView)
        val reg = Button(this).apply {
            text = "카호스 입고 등록"; textSize = 17f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            setTypeface(typeface, Typeface.BOLD); background = round(Color.parseColor("#1F7A4D"), 10f)
            setOnClickListener { registerIntake() }
        }
        intakeBox.addView(reg, LinearLayout.LayoutParams(-1, dp(52f)).apply { topMargin = dp(4f) })
        top.addView(intakeBox)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // ── 아래: [지우기] (셔터) [보내기]
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(14f), dp(16f), dp(14f), dp(28f)); setBackgroundColor(Color.parseColor("#99000000"))
        }
        repairBar = bottom
        val undo = Button(this).apply {
            text = "마지막\n지우기"; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            background = round(Color.parseColor("#5B6773"), 10f)
            setOnClickListener {
                val p = plate() ?: return@setOnClickListener
                if (LocalPhotos.deleteLast(this@CaptureActivity, p)) toast("마지막 사진을 지웠습니다")
                refreshCount()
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
            setOnClickListener { if (intake) shootForText() else shoot() }
        }
        bottom.addView(undo, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        bottom.addView(shutter, LinearLayout.LayoutParams(dp(84f), dp(84f)).apply { leftMargin = dp(28f); rightMargin = dp(28f) })
        bottom.addView(send, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        bottom.tag = listOf(undo, send)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(root)
        setMode(intent.getBooleanExtra("intake", false))
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 5)
    }

    private fun modeButton(label: String, on: () -> Unit) = Button(this).apply {
        text = label; textSize = 15f; isAllCaps = false; stateListAnimator = null
        setOnClickListener { on() }
    }

    private fun field(h: String, type: Int) = EditText(this).apply {
        hint = h; setHintTextColor(Color.LTGRAY); setTextColor(Color.WHITE); textSize = 19f; isSingleLine = true
        inputType = type; background = null; setPadding(0, dp(2f), 0, dp(2f))
    }

    private fun setMode(i: Boolean) {
        intake = i
        modeRepair.setTextColor(if (!i) Color.BLACK else Color.WHITE)
        modeRepair.background = round(if (!i) Color.WHITE else Color.parseColor("#44FFFFFF"), 8f)
        modeIntake.setTextColor(if (i) Color.BLACK else Color.WHITE)
        modeIntake.background = round(if (i) Color.WHITE else Color.parseColor("#44FFFFFF"), 8f)
        intakeBox.visibility = if (i) View.VISIBLE else View.GONE
        @Suppress("UNCHECKED_CAST")
        (repairBar.tag as? List<View>)?.forEach { it.visibility = if (i) View.INVISIBLE else View.VISIBLE }
        if (i) hintView.text = "번호판 · 계기판 · 전화번호를 차례로 찍으세요 (순서 상관없음). 틀린 글자는 칸을 눌러 고치면 됩니다."
        refreshCount()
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
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, ic)
                capture = ic
            } catch (e: Exception) { toast("카메라를 열지 못했습니다: ${e.message}") }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun plate(): String? {
        val p = Plates.normalize(plateEdit.text.toString())
        if (!Plates.isPlate(p)) { toast("차번호를 먼저 넣어 주세요 (예: 12가3456)"); plateEdit.requestFocus(); return null }
        return p
    }

    // ───────── 정비 사진 ─────────

    private fun shoot() {
        val ic = capture ?: return toast("카메라 준비 중입니다")
        val p = plate() ?: return
        val file = LocalPhotos.newFile(this, p)
        take(ic, file) { ok -> if (!ok) file.delete(); refreshCount() }
    }

    private fun sendNow() {
        val p = plate() ?: return
        if (LocalPhotos.count(this, p) == 0) return toast("찍은 정비 사진이 없습니다")
        // 플로팅 창에서 고른 차와 같을 때만 그 화면의 전화번호를 씀
        val ps = try { PlateService.get(this) } catch (_: Exception) { null }
        val ph = if (ps?.currentPlate?.let(Plates::normalize) == p) ps.currentPhone.orEmpty() else ""
        Contact.photo(this, p, ph)
        toast("${Plates.pretty(p)} 정비 사진 문자를 보냅니다")
        finish()
    }

    // ───────── 입고 등록 (글자 읽기) ─────────

    private fun shootForText() {
        val ic = capture ?: return toast("카메라 준비 중입니다")
        if (busy) return
        busy = true
        val file = File(cacheDir, "read_${System.currentTimeMillis()}.jpg")
        hintView.text = "글자 읽는 중…"
        take(ic, file) { ok ->
            if (!ok) { busy = false; file.delete(); return@take }
            try {
                reader.process(InputImage.fromFilePath(this, Uri.fromFile(file)))
                    .addOnSuccessListener { t -> fill(t.text); file.delete(); busy = false }
                    .addOnFailureListener { e -> hintView.text = "글자를 읽지 못했습니다: ${e.message}"; file.delete(); busy = false }
            } catch (e: Exception) { hintView.text = "글자를 읽지 못했습니다"; file.delete(); busy = false }
        }
    }

    /** 읽은 글자에서 차번호·전화번호·주행거리 찾기 */
    private fun fill(text: String) {
        val got = ArrayList<String>()
        val plate = Plates.find(text).map(Plates::normalize).firstOrNull { Plates.isPlate(it) }
        if (plate != null) { plateEdit.setText(plate); got.add("차번호 ${Plates.pretty(plate)}") }
        val phone = Phones.find(text).firstOrNull { it.startsWith("01") && Phones.isPhone(it) }
        if (phone != null) { phoneEdit.setText(Phones.pretty(phone)); got.add("전화 ${Phones.pretty(phone)}") }
        if (plate == null && phone == null) {
            odometer(text)?.let { kmEdit.setText(it); got.add("주행거리 ${it}km") }
        }
        hintView.text = if (got.isEmpty()) "글자를 찾지 못했습니다. 조금 더 가까이, 반듯하게 찍어 보세요."
            else "읽음: ${got.joinToString(", ")}"
        refreshCount()
    }

    /** 계기판 주행거리: 'km' 옆 숫자, 없으면 4자리 이상 정수 중 가장 큰 것 (시계·온도·구간거리 제외) */
    private fun odometer(text: String): String? {
        val withKm = Regex("(\\d{1,3}(?:[,.]\\d{3})+|\\d{3,7})\\s*(?:km|KM|Km|㎞)").findAll(text)
            .map { it.groupValues[1].filter(Char::isDigit) }.mapNotNull { it.toLongOrNull() }
            .filter { it in 1..2_000_000 }.maxOrNull()
        if (withKm != null) return withKm.toString()
        return Regex("(?<![\\d.:])(\\d{1,3}(?:,\\d{3})+|\\d{4,7})(?![\\d:]|\\.\\d)").findAll(text)
            .map { it.groupValues[1].filter(Char::isDigit) }.mapNotNull { it.toLongOrNull() }
            .filter { it in 1000..2_000_000 }.maxOrNull()?.toString()
    }

    private fun registerIntake() {
        val p = plate() ?: return
        val phone = phoneEdit.text.toString().filter(Char::isDigit)
        if (phone.isNotEmpty() && !Phones.isPhone(phone)) return toast("전화번호를 확인해 주세요")
        val km = kmEdit.text.toString().filter(Char::isDigit)
        val err = Intakes.start(this, p, phone, km)
        if (err != null) { hintView.text = err; return }
        toast("${Plates.pretty(p)} 카호스 입고 등록을 시작합니다. 휴대폰을 잠시 두세요.")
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

    private fun refreshCount() {
        if (intake) { countView.text = ""; return }
        val p = Plates.normalize(plateEdit.text.toString())
        val n = if (Plates.isPlate(p)) LocalPhotos.count(this, p) else 0
        countView.text = "정비 사진 ${n}장"
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
