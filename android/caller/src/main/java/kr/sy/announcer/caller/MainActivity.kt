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
    private lateinit var missed: TextView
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
            text = "성열카 매니저 도우미"; textSize = 22f; setTextColor(Color.parseColor("#1D2733")); setTypeface(typeface, Typeface.BOLD)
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

        // ── 못 받은 손님 기록 ──
        col.addView(TextView(this).apply {
            text = "못 받은 손님 기록"; textSize = 20f; setTextColor(Color.parseColor("#1D2733")); setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(36f), 0, dp(6f))
        })
        col.addView(TextView(this).apply {
            text = "바빠서 접수를 못 받고 돌려보낸 손님(전화·방문)이 있을 때마다 한 번 누르세요. 직원 채용 판단에 씁니다.\n" +
                "홈 화면 버튼이나 상단바 버튼을 추가해 두면 앱을 열지 않고 바로 누를 수 있어요."
            textSize = 15f; setTextColor(Color.parseColor("#5B6773")); setPadding(0, 0, 0, dp(12f))
        })
        missed = TextView(this).apply { textSize = 17f; setTextColor(Color.parseColor("#1D2733")); setTypeface(typeface, Typeface.BOLD) }
        col.addView(missed)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            text = "못 받은 손님 +1"; isAllCaps = false; textSize = 17f
            setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#D9480F"))
            setOnClickListener { MissedLog.add(this@MainActivity); refreshMissed() }
        }, LinearLayout.LayoutParams(0, dp(60f), 2f))
        row.addView(Button(this).apply {
            text = "취소"; isAllCaps = false; textSize = 15f
            setOnClickListener { MissedLog.undo(this@MainActivity); refreshMissed() }
        }, LinearLayout.LayoutParams(0, dp(60f), 1f).apply { leftMargin = dp(8f) })
        col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) })
        col.addView(Button(this).apply {
            text = "홈 화면에 버튼 추가"; isAllCaps = false; textSize = 16f
            setOnClickListener { pinWidget() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(12f) })
        col.addView(Button(this).apply {
            text = "상단바에 버튼 추가"; isAllCaps = false; textSize = 16f
            setOnClickListener { addTile() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(8f) })
        col.addView(Button(this).apply {
            text = "기록 보내기 (카톡 등)"; isAllCaps = false; textSize = 16f
            setOnClickListener {
                startActivity(android.content.Intent.createChooser(
                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, MissedLog.report(this@MainActivity)),
                    "못 받은 손님 기록 보내기"))
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(8f) })

        setContentView(android.widget.ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F6F7F4"))
            addView(col)
        })
    }

    override fun onResume() {
        super.onResume()
        refresh()
        refreshMissed()
        MissedLog.refreshAll(this)
    }

    private fun refreshMissed() {
        val days = MissedLog.trackedDays(this)
        val total = MissedLog.all(this).size
        val avg = if (days > 0) String.format(java.util.Locale.KOREA, "%.1f", total.toDouble() / days) else "0"
        missed.text = "오늘 ${MissedLog.today(this)}대 · 최근 7일 ${MissedLog.lastDays(this, 7)}대\n" +
            "전체 ${total}대 (${days}일간, 하루 평균 ${avg}대)"
    }

    /** 홈 화면에 위젯 놓기 (휴대폰이 '추가' 확인 창을 띄움) */
    private fun pinWidget() {
        val mgr = android.appwidget.AppWidgetManager.getInstance(this)
        val ok = mgr.isRequestPinAppWidgetSupported &&
            mgr.requestPinAppWidget(android.content.ComponentName(this, MissedWidget::class.java), null, null)
        if (!ok) android.widget.Toast.makeText(this,
            "홈 화면 빈 곳을 길게 누름 → 위젯 → '성열카 매니저 도우미' → '못 받은 손님'을 끌어다 놓으세요",
            android.widget.Toast.LENGTH_LONG).show()
    }

    /** 상단바 빠른 설정에 버튼 넣기 (안드로이드 13 이상은 확인 창 한 번) */
    private fun addTile() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                val sbm = getSystemService(android.app.StatusBarManager::class.java)
                sbm.requestAddTileService(
                    android.content.ComponentName(this, MissedTile::class.java),
                    "못 받은 손님 +1",
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_missed),
                    mainExecutor
                ) { }
                return
            } catch (_: Exception) {}
        }
        android.widget.Toast.makeText(this,
            "상단바를 두 번 내림 → 연필(편집) → '못 받은 손님 +1'을 위로 끌어 넣으세요",
            android.widget.Toast.LENGTH_LONG).show()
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
