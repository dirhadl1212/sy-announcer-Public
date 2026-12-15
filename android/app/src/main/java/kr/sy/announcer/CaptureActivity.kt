package kr.sy.announcer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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

/** 정비 사진 찍기: 셔터 한 번에 한 장씩 차번호별로 저장 → '고객에게 보내기' 한 번이면 사진 문자 */
class CaptureActivity : ComponentActivity() {
    companion object {
        fun open(ctx: Context, plate: String?) {
            ctx.startActivity(Intent(ctx, CaptureActivity::class.java)
                .putExtra("plate", plate ?: "")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }

    private lateinit var preview: PreviewView
    private lateinit var plateEdit: EditText
    private lateinit var countView: TextView
    private lateinit var shutter: Button
    private lateinit var flash: View
    private var capture: ImageCapture? = null

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        flash = View(this).apply { setBackgroundColor(Color.WHITE); alpha = 0f }
        root.addView(flash, FrameLayout.LayoutParams(-1, -1))

        // 위: 차번호 + 찍은 장수
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(30f), dp(14f), dp(10f)); setBackgroundColor(Color.parseColor("#99000000"))
        }
        plateEdit = EditText(this).apply {
            setText(Plates.pretty(intent.getStringExtra("plate").orEmpty()).takeIf { Plates.isPlate(Plates.normalize(it)) } ?: "")
            hint = "차번호"; setHintTextColor(Color.LTGRAY); setTextColor(Color.WHITE); textSize = 22f
            setTypeface(typeface, Typeface.BOLD); isSingleLine = true
            background = null
            setOnFocusChangeListener { _, f -> if (!f) refreshCount() }
        }
        top.addView(plateEdit, LinearLayout.LayoutParams(0, -2, 1f))
        countView = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f }
        top.addView(countView)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // 아래: [지우기] (셔터) [보내기]
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(14f), dp(16f), dp(14f), dp(28f)); setBackgroundColor(Color.parseColor("#99000000"))
        }
        val undo = Button(this).apply {
            text = "마지막\n지우기"; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            background = round(Color.parseColor("#5B6773"), 10f)
            setOnClickListener {
                val p = plate() ?: return@setOnClickListener
                if (LocalPhotos.deleteLast(this@CaptureActivity, p)) toast("마지막 사진을 지웠습니다")
                refreshCount()
            }
        }
        bottom.addView(undo, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        shutter = Button(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(6f), Color.parseColor("#1F5FA8")) }
            stateListAnimator = null
            setOnClickListener { shoot() }
        }
        bottom.addView(shutter, LinearLayout.LayoutParams(dp(84f), dp(84f)).apply { leftMargin = dp(28f); rightMargin = dp(28f) })
        val send = Button(this).apply {
            text = "고객에게\n보내기"; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
            setTypeface(typeface, Typeface.BOLD)
            background = round(Color.parseColor("#1F7A4D"), 10f)
            setOnClickListener { sendNow() }
        }
        bottom.addView(send, LinearLayout.LayoutParams(dp(84f), dp(64f)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(root)
        refreshCount()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 5)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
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

    private fun shoot() {
        val ic = capture ?: return toast("카메라 준비 중입니다")
        val p = plate() ?: return
        val file = LocalPhotos.newFile(this, p)
        shutter.isEnabled = false
        flash.alpha = 0.7f; flash.animate().alpha(0f).setDuration(250).start()
        ic.targetRotation = display?.rotation ?: 0
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) { shutter.isEnabled = true; refreshCount() }
                override fun onError(e: ImageCaptureException) { shutter.isEnabled = true; file.delete(); toast("사진 저장 실패: ${e.message}") }
            })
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

    private fun refreshCount() {
        val p = Plates.normalize(plateEdit.text.toString())
        val n = if (Plates.isPlate(p)) LocalPhotos.count(this, p) else 0
        countView.text = "찍은 사진 ${n}장"
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
