package kr.sy.announcer.caller

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** 전화 권한만 허용받는 화면 */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var btn: Button

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(32f), dp(24f), dp(24f))
            setBackgroundColor(Color.parseColor("#F6F7F4"))
        }
        col.addView(TextView(this).apply {
            text = "안내방송 전화·문자 도우미"; textSize = 22f; setTextColor(Color.parseColor("#1D2733")); setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "안내방송 앱의 📞 전화·완료 문자 버튼(휴대폰·태블릿·PC)을 누르면 이 휴대폰에서 바로 전화를 걸고 문자를 보냅니다.\n카호스 화면에 번호가 없으면 휴대폰 연락처에서 차번호(예: 83머4472)가 들어간 이름을 찾아 겁니다.\n카호스에서 차량을 열면 고객 번호를 연락처(구글 계정)에 차번호 이름으로 자동 저장합니다. 이미 있는 번호는 건드리지 않습니다.\n권한만 허용해 두면, 이 앱은 따로 열 필요가 없습니다."
            textSize = 15f; setTextColor(Color.parseColor("#5B6773")); setPadding(0, dp(10f), 0, dp(20f))
        })
        status = TextView(this).apply { textSize = 17f; setTypeface(typeface, Typeface.BOLD) }
        col.addView(status)
        btn = Button(this).apply {
            text = "전화·문자·연락처 권한 허용"; isAllCaps = false; textSize = 16f
            setOnClickListener { requestPermissions(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS), 1) }
        }
        col.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(16f) })
        col.addView(TextView(this).apply {
            text = "버전 " + packageManager.getPackageInfo(packageName, 0).versionName
            textSize = 13f; setTextColor(Color.parseColor("#5B6773")); setPadding(0, dp(20f), 0, 0)
        })
        setContentView(col)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun refresh() {
        val ok = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED
        status.text = if (ok) "✓ 준비 완료 — 원터치 전화·문자·연락처 자동 저장 사용 가능" else "✕ 전화·문자·연락처 권한이 필요합니다"
        status.setTextColor(Color.parseColor(if (ok) "#1F7A4D" else "#B3261E"))
        btn.visibility = if (ok) android.view.View.GONE else android.view.View.VISIBLE
    }
}
