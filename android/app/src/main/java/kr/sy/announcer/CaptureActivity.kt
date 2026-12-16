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
 * 카메라 하나로 다 함 — 찍을 때마다 글자를 읽어서 알아서 나눔
 *  - 번호판·전화번호·계기판(km) 사진 → 입고 정보로 읽고 사진은 바로 지움 (고객에게 절대 안 나감)
 *      세 가지가 다 모이면 카호스 입고 등록 자동 시작
 *  - 그 밖의 사진 → 정비 사진: 플로팅 창에 잡힌 차번호에 자동 저장 → '고객에게 보내기'로 사진 문자
 */
class CaptureActivity : ComponentActivity() {
    companion object {
        fun open(ctx: Context) {
            ctx.startActivity(Intent(ctx, CaptureActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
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
    private var busy = false
    private var started = false
    private val reader by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    /** 정비 사진을 붙일 차 = 플로팅 창에 잡힌 차 */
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
            text = "정비 사진은 그냥 찍으면 됩니다.\n입고 차는 번호판·계기판·전화번호를 찍으면 카호스에 자동 입고 등록됩니다."
        }
        top.addView(hintView)

        // 입고 정보 칸 (번호판·전화·계기판을 읽으면 나타남)
        intakeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f)); background = round(Color.parseColor("#33FFFFFF"), 8f)
        }
        intakeBox.addView(TextView(this).apply { text = "🚗 입고 정보 (틀리면 눌러서 고치기)"; setTextColor(Color.WHITE); textSize = 13f })
        plateEdit = field("차번호", InputType.TYPE_CLASS_TEXT)
        phoneEdit = field("고객 전화번호", InputType.TYPE_CLASS_PHONE)
        kmEdit = field("주행거리 (km)", InputType.TYPE_CLASS_NUMBER)
        intakeBox.addView(plateEdit); intakeBox.addView(phoneEdit); intakeBox.addView(kmEdit)
        val reg = Button(this).apply {
            text = "지금 카호스 입고 등록"; textSize = 15f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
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
                val p = repairPlate() ?: return@setOnClickListener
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
        bottom.addView(undo, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        bottom.addView(shutter, LinearLayout.LayoutParams(dp(84f), dp(84f)).apply { leftMargin = dp(28f); rightMargin = dp(28f) })
        bottom.addView(send, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(root)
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
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, ic)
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
        val plate = Plates.find(text).map(Plates::normalize).firstOrNull { Plates.isPlate(it) }
        val phone = Phones.find(text).firstOrNull { it.startsWith("01") && Phones.isPhone(it) }
        val km = if (plate == null && phone == null) odometer(text) else null
        if (plate != null) { plateEdit.setText(plate); got.add("차번호 ${Plates.pretty(plate)}") }
        if (phone != null) { phoneEdit.setText(Phones.pretty(phone)); got.add("전화 ${Phones.pretty(phone)}") }
        if (km != null) { kmEdit.setText(km); got.add("주행거리 ${km}km") }

        if (got.isNotEmpty()) {
            // 입고용 사진: 글자만 쓰고 지움
            tmp.delete()
            intakeBox.visibility = View.VISIBLE
            hintView.text = "입고 정보 읽음: ${got.joinToString(", ")}"
            maybeAutoIntake()
        } else {
            // 정비 사진: 플로팅 창의 차에 저장
            val p = repairPlate()
            if (p == null) { tmp.delete(); toast("플로팅 창에 차번호가 없어 정비 사진을 저장하지 못했습니다"); return }
            val dst = LocalPhotos.newFile(this, p)
            if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
            hintView.text = "정비 사진 저장 → ${Plates.pretty(p)}"
        }
        refresh()
    }

    /** 차번호·전화번호·주행거리가 다 모이면 바로 카호스 입고 등록 */
    private fun maybeAutoIntake() {
        val p = Plates.normalize(plateEdit.text.toString())
        val ph = phoneEdit.text.toString().filter(Char::isDigit)
        val km = kmEdit.text.toString().filter(Char::isDigit)
        if (!started && Plates.isPlate(p) && Phones.isPhone(ph) && km.isNotEmpty()) registerIntake()
    }

    /** 계기판 주행거리: 'km'·'ODO' 가 보이는 사진에서만 (정비 사진 속 부품 번호를 잘못 읽지 않게) */
    private fun odometer(text: String): String? {
        val withKm = Regex("(\\d{1,3}(?:[,.]\\d{3})+|\\d{3,7})\\s*(?:km|KM|Km|㎞)").findAll(text)
            .map { it.groupValues[1].filter(Char::isDigit) }.mapNotNull { it.toLongOrNull() }
            .filter { it in 1..2_000_000 }.maxOrNull()
        if (withKm != null) return withKm.toString()
        if (!Regex("ODO|km|KM|㎞|주행").containsMatchIn(text)) return null
        return Regex("(?<![\\d.:])(\\d{1,3}(?:,\\d{3})+|\\d{4,7})(?![\\d:]|\\.\\d)").findAll(text)
            .map { it.groupValues[1].filter(Char::isDigit) }.mapNotNull { it.toLongOrNull() }
            .filter { it in 1000..2_000_000 }.maxOrNull()?.toString()
    }

    private fun registerIntake() {
        val p = Plates.normalize(plateEdit.text.toString())
        if (!Plates.isPlate(p)) return toast("번호판을 먼저 찍어 주세요")
        val phone = phoneEdit.text.toString().filter(Char::isDigit)
        if (phone.isNotEmpty() && !Phones.isPhone(phone)) return toast("전화번호를 확인해 주세요")
        val km = kmEdit.text.toString().filter(Char::isDigit)
        val err = Intakes.start(this, p, phone, km)
        if (err != null) { hintView.text = err; return }
        started = true
        toast("${Plates.pretty(p)} 카호스 입고 등록을 시작합니다. 휴대폰을 잠시 두세요.")
        finish()
    }

    // ───────── 정비 사진 보내기 ─────────

    private fun sendNow() {
        val p = repairPlate() ?: return toast("플로팅 창에 차번호가 없습니다")
        if (LocalPhotos.count(this, p) == 0) return toast("${Plates.pretty(p)} 정비 사진이 없습니다")
        val ps = try { PlateService.get(this) } catch (_: Exception) { null }
        Contact.photo(this, p, ps?.currentPhone.orEmpty())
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

    private fun refresh() {
        val p = repairPlate()
        repairView.text = if (p == null) "정비 사진: 플로팅 창에 차번호 없음"
            else "정비 사진 → ${Plates.pretty(p)}  (${LocalPhotos.count(this, p)}장)"
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
