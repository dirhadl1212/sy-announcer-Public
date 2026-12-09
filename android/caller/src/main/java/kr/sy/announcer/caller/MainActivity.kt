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
    private var asked = false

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
            setOnClickListener {
                if (asked) {
                    // 한 번 거절하면 다시 묻지 않는 휴대폰이 있음 → 앱 설정 화면에서 직접 허용
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", packageName, null)))
                } else requestPermissions(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS), 1)
            }
        }
        col.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(16f) })
        col.addView(TextView(this).apply {
            text = "지금 버전 " + packageManager.getPackageInfo(packageName, 0).versionName
            textSize = 13f; setTextColor(Color.parseColor("#5B6773")); setPadding(0, dp(24f), 0, 0)
        })
        // 도우미 새 버전 받기 (받은 파일을 열면 '업데이트' 설치 화면이 뜸)
        col.addView(Button(this).apply {
            text = "새 버전 받기 (업데이트)"; isAllCaps = false; textSize = 16f
            setOnClickListener {
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/dirhadl1212/sy-announcer-Public/releases/latest/download/sy-caller.apk")))
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(8f) })
        setContentView(col)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        asked = true
        refresh()
        if (btn.visibility == android.view.View.VISIBLE) btn.text = "설정에서 권한 허용 (권한 → 연락처 · 전화 · SMS)"
    }

    private fun refresh() {
        val ok = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED
        status.text = if (ok) "✓ 준비 완료 — 원터치 전화·문자·연락처 자동 저장 사용 가능"
            else "✕ 아래 버튼을 눌러 권한을 허용하세요 (연락처 자동 저장에는 '연락처' 권한 필요)"
        status.setTextColor(Color.parseColor(if (ok) "#1F7A4D" else "#B3261E"))
        btn.visibility = if (ok) android.view.View.GONE else android.view.View.VISIBLE
    }
}
