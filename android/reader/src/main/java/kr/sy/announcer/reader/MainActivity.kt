package kr.sy.announcer.reader

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** 접근성 켜는 곳으로 안내만 하는 화면 */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(32f), dp(24f), dp(24f))
            setBackgroundColor(Color.parseColor("#F6F7F4"))
        }
        col.addView(TextView(this).apply {
            text = "성열카 차번호 인식"; textSize = 22f; setTextColor(Color.parseColor("#1D2733")); setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "카호스 화면의 차번호·전화번호를 읽어 성열카 매니저에 넘겨 주는 앱입니다.\n" +
                "접근성에서 한 번만 켜 두면, 성열카 매니저를 업데이트해도 꺼지지 않습니다."
            textSize = 15f; setTextColor(Color.parseColor("#5B6773")); setPadding(0, dp(10f), 0, dp(20f))
        })
        status = TextView(this).apply { textSize = 17f; setTypeface(typeface, Typeface.BOLD) }
        col.addView(status)
        col.addView(Button(this).apply {
            text = "접근성에서 켜기"; isAllCaps = false; textSize = 16f
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(16f) })
        col.addView(TextView(this).apply {
            text = "접근성 → 설치된 앱 → '성열카 차번호 인식' → 켜기\n(켜기가 안 눌리면: 설정 → 애플리케이션 → 성열카 차번호 인식 → ⋮ → 제한된 설정 허용)"
            textSize = 13f; setTextColor(Color.parseColor("#5B6773")); setPadding(0, dp(14f), 0, 0)
        })
        setContentView(col)
    }

    override fun onResume() {
        super.onResume()
        val on = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').any { it.startsWith("$packageName/") }
        status.text = if (on) "✓ 켜져 있음" else "✕ 꺼져 있음"
        status.setTextColor(Color.parseColor(if (on) "#1F7A4D" else "#B3261E"))
    }
}
