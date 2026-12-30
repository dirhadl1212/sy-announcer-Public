package kr.sy.announcer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** 설정 / 상태 화면 */
@SuppressLint("SetTextI18n", "UseSwitchCompatOrMaterialCode")
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val INK = Color.parseColor("#1D2733")
    private val SUB = Color.parseColor("#5B6773")
    private val OK = Color.parseColor("#1F7A4D")
    private val BAD = Color.parseColor("#B3261E")

    private lateinit var accRow: TextView
    private lateinit var ovRow: TextView
    private lateinit var ovBtn: Button
    private lateinit var accBtn: Button
    private lateinit var notiRow: TextView
    private lateinit var notiBtn: Button
    private lateinit var linkView: TextView
    private lateinit var ipBox: LinearLayout
    private lateinit var helperBtn: Button
    private lateinit var diagView: TextView
    private lateinit var batRow: TextView
    private lateinit var batBtn: Button
    private lateinit var ipView: TextView
    private var showCode = false
    private lateinit var voiceView: TextView
    private lateinit var settingsScroll: ScrollView
    private lateinit var updateMessage: TextView
    private lateinit var updateProgress: ProgressBar
    private lateinit var updateAction: Button
    private lateinit var updateHint: TextView
    private lateinit var updatePermission: Button
    private lateinit var logView: TextView

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private val statusListener: (String, Boolean) -> Unit = { msg, _ -> if (::logView.isInitialized) logView.text = msg }

    private val updateObserver: (Updater.ViewState) -> Unit = { state ->
        val percent = state.percent?.coerceIn(0, 100)
        updateMessage.text = if (percent != null && '%' !in state.text) "${state.text}  $percent%" else state.text
        updateProgress.visibility = if (percent == null) View.GONE else View.VISIBLE
        if (percent != null) updateProgress.progress = percent
        updateAction.text = state.button
        updateAction.isEnabled = state.enabled
        updateAction.alpha = if (state.enabled) 1f else 0.6f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.statusBarColor = INK
        AnnounceService.start(this)
        settingsScroll = build()
        setContentView(settingsScroll)
        Status.add(statusListener)
        if (savedInstanceState != null) intent.removeExtra("update")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onDestroy() {
        Status.remove(statusListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // 바로가기·알림·최근 앱 복귀는 모두 여기서 한 번만 확인한다.
        val fromNotification = intent.getBooleanExtra("update", false)
        intent.removeExtra("update")
        if (fromNotification) settingsScroll.scrollTo(0, 0)
        Updater.enter(this, fromNotification, updateObserver)
        AccessKeeper.trySelfEnable(this)
        Guard.reset() // 사장님이 앱을 직접 열면 차단 풀림 (내 기기가 실수로 막혔을 때)
        refresh()
    }

    override fun onPause() {
        Updater.leave(updateObserver)
        super.onPause()
    }

    // ───────── 화면 구성 ─────────
    private lateinit var col: LinearLayout

    private fun build(): ScrollView {
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(16f), dp(20f), dp(32f))
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#F6F7F4")); addView(col) }

        col.addView(TextView(this).apply {
            text = "성열카 매니저"; textSize = 24f; setTextColor(INK); setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(small("버전 ${BuildConfig.VERSION_NAME}"))
        updateMessage = statusRow().apply { text = "새 버전 확인 중…" }
        col.addView(updateMessage, lp(top = 10f))
        updateProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        col.addView(updateProgress, lp(top = 4f))
        updateAction = action("업데이트 확인") { Updater.action(this) }.apply {
            isEnabled = false
            setTypeface(typeface, Typeface.BOLD)
        }
        col.addView(updateAction, lp(top = 8f, h = 48f))
        col.addView(Switch(this).apply {
            text = "자동 업데이트"; textSize = 16f
            isChecked = prefs.autoUpdate
            setOnCheckedChangeListener { _, enabled ->
                Updater.setEnabled(this@MainActivity, enabled)
                updateStatus()
            }
        }, lp(top = 4f, h = 48f))
        updateHint = small("")
        col.addView(updateHint)
        updatePermission = action("업데이트 설치 권한 설정") {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                android.widget.Toast.makeText(this, "기기 설정에서 이 앱의 설치 권한을 확인해 주세요.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        col.addView(updatePermission, lp(top = 6f, h = 44f))

        section("준비 상태")
        accRow = statusRow(); accBtn = action("켜기") { openAccessibility() }
        row(accRow, accBtn)
        ovRow = statusRow(); ovBtn = action("허용") { startActivity(AccessKeeper.overlayIntent(this)) }
        row(ovRow, ovBtn)
        notiRow = statusRow(); notiBtn = action("허용") { askNotification() }
        row(notiRow, notiBtn)
        batRow = statusRow(); batBtn = action("설정") { askBattery() }
        row(batRow, batBtn)

        section("방송 스피커")
        col.addView(small("블루투스 스피커가 연결된 기기는 '이 기기', 휴대폰처럼 스피커가 없는 기기는 '태블릿으로 보내기'를 고르세요."))
        val outGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        outGroup.addView(RadioButton(this).apply { text = "이 기기 스피커로 방송"; id = 201; textSize = 15f })
        outGroup.addView(RadioButton(this).apply { text = "태블릿으로 보내기 (태블릿 스피커로 방송)"; id = 202; textSize = 15f })
        outGroup.check(if (prefs.forward) 202 else 201)
        col.addView(outGroup)
        val fwdBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fwdBox.addView(label("태블릿 주소"))
        fwdBox.addView(field(prefs.forwardHost, "예: 192.168.0.23") { prefs.forwardHost = it })
        fwdBox.addView(label("연결 코드"))
        fwdBox.addView(field(prefs.forwardCode, "4자리") { prefs.forwardCode = it }.apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        })
        val pingResult = small("")
        fwdBox.addView(action("연결 확인") { pingResult.text = "확인 중…"; Remote.ping(this) { pingResult.text = it } }, lp(top = 8f, h = 44f))
        fwdBox.addView(pingResult)
        col.addView(fwdBox)
        fwdBox.visibility = if (prefs.forward) View.VISIBLE else View.GONE
        outGroup.setOnCheckedChangeListener { _, id ->
            prefs.forward = id == 202
            fwdBox.visibility = if (prefs.forward) View.VISIBLE else View.GONE
            ipBox.visibility = if (prefs.forward) View.GONE else View.VISIBLE
        }

        ipBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val mainCol = col
        col = ipBox
        section("PC·휴대폰에서 이 기기로 방송하기")
        col.addView(small("스피커가 연결된 이 기기의 값입니다. PC 크롬 안내방송 설정(⚙)과 휴대폰 앱의 '태블릿으로 보내기'에 입력하세요. 같은 와이파이여야 합니다."))
        ipView = TextView(this).apply {
            textSize = 22f; setTextColor(INK); setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(8f).toFloat(); setStroke(dp(1f), Color.parseColor("#C3C9C2")) }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        ipView.setOnClickListener {
            showCode = !showCode; refresh()
            if (showCode) ipView.postDelayed({ showCode = false; refresh() }, 10_000)
        }
        col.addView(ipView, lp(top = 8f))
        col = mainCol
        col.addView(ipBox)

        section("방송 문구")
        col.addView(small("{차번호} 자리에 차번호가 들어갑니다."))
        col.addView(label("정비 완료 호출"))
        col.addView(edit(prefs.tplDone) { prefs.tplDone = it })
        col.addView(label("작업장 호출"))
        col.addView(edit(prefs.tplCheck) { prefs.tplCheck = it })

        section("소리")
        col.addView(label("반복 횟수"))
        val rg = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        for (n in 1..3) rg.addView(RadioButton(this).apply {
            text = "${n}번"; id = 100 + n; textSize = 15f; setPadding(0, 0, dp(16f), 0)
        })
        rg.check(100 + prefs.repeat)
        rg.setOnCheckedChangeListener { _, id -> prefs.repeat = id - 100 }
        col.addView(rg)

        val rateLabel = label("말 속도 ${"%.2f".format(prefs.rate)}")
        col.addView(rateLabel)
        col.addView(SeekBar(this).apply {
            max = 14 // 0.6 ~ 1.3
            progress = ((prefs.rate - 0.6f) / 0.05f).toInt().coerceIn(0, 14)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val r = 0.6f + p * 0.05f
                    prefs.rate = r
                    rateLabel.text = "말 속도 ${"%.2f".format(r)}"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        col.addView(Switch(this).apply {
            text = "방송 전 차임벨 (딩-동-댕-동)"; textSize = 15f; isChecked = prefs.chime
            setOnCheckedChangeListener { _, b -> prefs.chime = b }
        }, lp(top = 6f))

        voiceView = small("")
        col.addView(voiceView, lp(top = 10f))
        val voiceRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        voiceRow.addView(action("음성 엔진 바꾸기") { openTtsSettings() }, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { rightMargin = dp(8f) })
        voiceRow.addView(action("미리 듣기") {
            if (prefs.forward) Remote.send(this, "done", "12가3456") else Announcer.get(this).enqueue("done", "12가3456", "미리 듣기")
        }, LinearLayout.LayoutParams(0, dp(48f), 1f))
        col.addView(voiceRow, lp(top = 6f))
        col.addView(small("더 자연스러운 목소리: 음성 엔진을 'Samsung TTS' 또는 'Google 음성 인식 및 합성'으로 고르고, 한국어 음성 데이터를 받아 두세요. 바꾼 뒤 이 화면으로 돌아오면 바로 적용됩니다."))

        col.addView(label("안내방송만 블루투스 스피커로 (삼성 태블릿)"))
        col.addView(small("유튜브·알림 같은 다른 소리는 태블릿에서 나오고 안내방송만 스피커로 나가게 하려면:\n설정 → 소리 및 진동 → 별도 앱 사운드 → 켜기 → 앱: '대기실 안내방송' 선택 → 오디오 기기: 블루투스 스피커 선택"))

        section("플로팅 창")
        col.addView(small("카호스를 열면 접힌 창이 나타나고 다른 앱으로 이동하면 사라집니다. 입고 등록이 완료되면 다시 접힙니다."))

        section("고객 전화·완료 문자")
        col.addView(small("카호스 화면에서 차번호와 함께 고객 전화번호를 찾아 플로팅 창에 보여 줍니다. 어느 기기에서 눌러도 전화와 문자는 사장님 휴대폰에서 나갑니다."))
        linkView = small("")
        col.addView(linkView, lp(top = 6f))
        helperBtn = action("전화·문자 도우미 설치") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/dirhadl1212/sy-announcer-Public/releases/latest/download/sy-caller.apk")))
        }
        col.addView(helperBtn, lp(top = 6f, h = 44f))
        col.addView(label("완료 문자 문구"))
        col.addView(edit(prefs.smsTemplate) { prefs.smsTemplate = it })
        col.addView(small("{차번호} 자리에 차번호가 들어갑니다. 문구는 휴대폰 앱의 것이 쓰입니다."))

        section("정비 사진 문자")
        col.addView(small("[추천] 휴대폰 '📸 카메라'로 찍으면 플로팅 창에 잡힌 차번호로 보관됩니다. (번호판·계기판·전화번호 사진은 카호스 입고 등록에만 쓰고 보내지 않음) '고객에게 보내기'나 '📷 정비 사진 문자'를 누르면 그 사진이 고객에게 사진 문자로 나가고, 보낸 사진은 비워집니다. 카호스 필요 없음.\n\n찍은 사진이 없으면 예전처럼 카호스에 등록한 사진을 PC 크롬을 거쳐 보냅니다. (차번호·계기판 사진은 보내지 않음)"))
        col.addView(action("📸 카메라 (정비 사진·입고 등록)") { CaptureActivity.open(this) }, lp(top = 8f, h = 52f))
        col.addView(label("카호스 아이디"))
        val chUser = field(prefs.carhosUser, "아이디") { }
        col.addView(chUser)
        col.addView(label("카호스 비밀번호"))
        val chPass = field("", if (prefs.carhosPass.isNotBlank()) "저장됨 (바꿀 때만 입력)" else "비밀번호") { }.apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        col.addView(chPass)
        val chState = small(if (Carhos.loggedIn(this)) "✓ 카호스 로그인됨 (${prefs.carhosUser})" else "아직 로그인하지 않았습니다.")
        col.addView(action("카호스 로그인") {
            val u = chUser.text.toString().trim()
            val pw = chPass.text.toString().ifBlank { prefs.carhosPass }
            if (u.isEmpty() || pw.isEmpty()) { chState.text = "아이디와 비밀번호를 입력하세요."; return@action }
            chState.text = "로그인 중…"
            Thread {
                val msg = try { Carhos.login(this, u, pw); "✓ 카호스 로그인됨 ($u)" }
                    catch (e: Carhos.LoginError) { "✕ ${e.message}" }
                    catch (e: Exception) { "✕ 카호스에 연결하지 못했습니다. (${e.message})" }
                runOnUiThread { chState.text = msg; if (msg.startsWith("✓")) chPass.setText("") }
            }.start()
        }, lp(top = 8f, h = 44f))
        col.addView(chState)
        col.addView(label("사진 문자 문구"))
        col.addView(edit(prefs.photoTemplate) { prefs.photoTemplate = it })

        section("카호스 화면 기록 (자동 입고 문제 해결용)")
        col.addView(small("자동 입고가 멈추면 그때 카호스 화면 구조와 누른 순서를 자동으로 기록합니다. 아래 GitHub 비공개 저장소와 토큰을 넣어 두면 바로 올라가서 스크린샷을 보내지 않아도 됩니다.\n'화면 기록 모드'를 켜 두면 카호스에서 처음 보는 화면마다, 그리고 잘 끝난 입고도 기록합니다 (테스트용으로 하루 정도만 켜 두세요)."))
        col.addView(Switch(this).apply {
            text = "화면 기록 모드"; textSize = 15f; isChecked = prefs.diagRecord
            setOnCheckedChangeListener { _, b -> Diag.setRecording(this@MainActivity, b) }
        }, lp(top = 6f))
        col.addView(label("GitHub 저장소 (비공개)"))
        col.addView(field(prefs.diagRepo, "예: dirhadl1212/sy-carhos-dumps") { prefs.diagRepo = it })
        col.addView(label("GitHub 토큰"))
        col.addView(field("", if (prefs.diagToken.isNotBlank()) "저장됨 (바꿀 때만 입력)" else "github_pat_…") { if (it.isNotBlank()) prefs.diagToken = it }.apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        })
        diagView = small("")
        col.addView(action("기록 지금 올리기") {
            diagView.text = "올리는 중…"
            Diag.upload(this) { m -> runOnUiThread { diagView.text = diagText(m) } }
        }, lp(top = 8f, h = 44f))
        col.addView(diagView)

        section("최근 방송")
        logView = small(Status.last.ifEmpty { "아직 방송한 기록이 없습니다." })
        col.addView(logView)

        return scroll
    }

    private fun lp(top: Float = 0f, h: Float = -1f) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        if (h < 0) LinearLayout.LayoutParams.WRAP_CONTENT else dp(h)
    ).apply { topMargin = dp(top) }

    private fun section(t: String) = col.addView(TextView(this).apply {
        text = t; textSize = 17f; setTextColor(INK); setTypeface(typeface, Typeface.BOLD)
    }, lp(top = 26f))

    private fun label(t: String) = TextView(this).apply {
        text = t; textSize = 14f; setTextColor(Color.parseColor("#3C4752")); setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(10f), 0, dp(4f))
    }

    private fun small(t: String) = TextView(this).apply { text = t; textSize = 13.5f; setTextColor(SUB); setPadding(0, dp(4f), 0, 0) }

    private fun statusRow() = TextView(this).apply { textSize = 15f; setTextColor(INK) }

    private fun action(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 14f; setTextColor(INK); stateListAnimator = null
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(8f).toFloat(); setStroke(dp(1f), Color.parseColor("#9AA4AD")) }
        setOnClickListener { onClick() }
    }

    private fun row(left: TextView, right: Button) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(right, LinearLayout.LayoutParams(dp(96f), dp(44f)))
        col.addView(r, lp(top = 8f))
    }

    private fun field(value: String, hint: String, save: (String) -> Unit) = EditText(this).apply {
        setText(value); this.hint = hint; textSize = 16f; isSingleLine = true
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(8f).toFloat(); setStroke(dp(1f), Color.parseColor("#C3C9C2")) }
        setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { save(s?.toString().orEmpty()) }
        })
    }

    private fun edit(value: String, save: (String) -> Unit) = EditText(this).apply {
        setText(value); textSize = 15f; minLines = 2
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(8f).toFloat(); setStroke(dp(1f), Color.parseColor("#C3C9C2")) }
        setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val t = s?.toString().orEmpty()
                if (t.contains("{차번호}")) save(t)
            }
        })
    }

    // ───────── 상태 갱신 ─────────
    private fun mark(v: TextView, ok: Boolean, okText: String, badText: String, btn: Button) {
        v.text = if (ok) "✓ $okText" else "✕ $badText"
        v.setTextColor(if (ok) OK else BAD)
        btn.visibility = if (ok) View.INVISIBLE else View.VISIBLE
    }

    private fun updateStatus() {
        val enabled = prefs.autoUpdate
        val allowed = UpdateInstall.allowed(this)
        updatePermission.visibility = if (enabled && !allowed) View.VISIBLE else View.GONE
        updateHint.text = when {
            !enabled -> "앱을 열 때마다 새 버전을 확인합니다. 다운로드는 위 버튼을 눌러 시작하세요."
            !allowed -> "앱을 열면 새 버전을 자동으로 받습니다. 설치하려면 아래에서 권한을 허용해 주세요."
            Build.VERSION.SDK_INT < 31 -> "앱을 열면 새 버전을 자동으로 받습니다. 설치할 때 기기에서 승인해 주세요."
            else -> "앱을 열면 새 버전을 자동으로 받습니다. 화면이 꺼지고 작업이 끝나면 설치를 시도합니다. 기기에서 승인을 요청할 수 있습니다."
        }
    }

    private fun refresh() {
        if (!::accRow.isInitialized) return
        val readerIn = AccessKeeper.readerInstalled(this)
        val accOn = isAccessibilityOn()
        val readerOld = readerIn && (AccessKeeper.readerCode(this) ?: 0L) < AccessKeeper.READER_VERSION
        mark(accRow, accOn && !readerOld, "차번호 인식 켜짐 (업데이트해도 유지)",
            when {
                !readerIn -> "'성열카 차번호 인식' 앱 없음 (설치 필요)"
                readerOld -> "'성열카 차번호 인식' 새 버전이 있습니다 (업데이트 후 접근성 다시 켜기)"
                else -> "차번호 인식 꺼짐 ('성열카 차번호 인식' 켜기)"
            }, accBtn)
        accBtn.text = when { !readerIn -> "설치"; readerOld -> "업데이트"; else -> "켜기" }
        mark(ovRow, Settings.canDrawOverlays(this), "플로팅 창 허용됨", "'다른 앱 위에 표시' 허용 필요 (플로팅 창)", ovBtn)

        val notiOk = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        mark(notiRow, notiOk, "알림 허용됨", "알림 꺼짐 (대기 상태 표시용)", notiBtn)

        val pm = getSystemService(PowerManager::class.java)
        val batOk = pm.isIgnoringBatteryOptimizations(packageName)
        mark(batRow, batOk, "절전 예외 설정됨", "절전 때문에 PC 방송이 끊길 수 있음", batBtn)


        linkView.text = when {
            Contact.isPhone(this) && !Contact.helperInstalled(this) ->
                "원터치 전화·자동 문자를 쓰려면 '전화·문자 도우미' 앱을 설치하세요. (없으면 전화·문자 화면만 열림)"
            Contact.isPhone(this) && Contact.helperOutdated(this) ->
                "'전화·문자 도우미'를 새 버전으로 업데이트하세요. (완료 문자 자동 발송이 들어 있음)"
            Contact.isPhone(this) && prefs.forward && prefs.forwardHost.isNotBlank() ->
                "✓ 이 휴대폰이 전화·문자 담당입니다. 태블릿·PC에서 누르면 이 휴대폰에서 바로 전화가 걸립니다."
            Contact.isPhone(this) -> "이 휴대폰에서 누른 전화는 바로 걸립니다. 태블릿·PC에서도 쓰려면 위 '방송 스피커'를 '태블릿으로 보내기'로 설정하세요."
            Contact.phoneOnline() -> "✓ 전화·문자 담당 휴대폰 연결됨 (${prefs.phoneHost})"
            prefs.phoneSeen > 0 -> "휴대폰이 연결되어 있지 않습니다 (마지막 연결: ${java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.KOREA).format(java.util.Date(prefs.phoneSeen))})"
            else -> "아직 연결된 휴대폰이 없습니다. 휴대폰 앱에서 '태블릿으로 보내기'를 설정하면 자동으로 연결됩니다."
        }
        val needHelper = Contact.isPhone(this) && (!Contact.helperInstalled(this) || Contact.helperOutdated(this))
        helperBtn.visibility = if (needHelper) View.VISIBLE else View.GONE
        helperBtn.text = if (Contact.helperInstalled(this)) "전화·문자 도우미 업데이트" else "전화·문자 도우미 설치"

        val ip = AnnounceService.localIp()
        // 휴대폰에서 '태블릿으로 보내기'를 쓰면 이 칸은 필요 없음 (헷갈리지 않게 숨김)
        ipBox.visibility = if (prefs.forward) View.GONE else View.VISIBLE
        val shown = if (showCode) prefs.code else "●●●●  (눌러서 보기)"
        ipView.text = if (ip != null) "이 기기 주소  $ip\n연결 코드     $shown"
        else "와이파이에 연결되어 있지 않습니다\n연결 코드    $shown"

        if (!Status.speaking) Announcer.get(this).reloadEngine()
        voiceView.postDelayed({
            val v = Announcer.get(this).voiceName
            voiceView.text = "현재 음성: " + v.ifEmpty { "기본 음성" }
        }, 1500)

        diagView.text = diagText(prefs.diagStatus)
        if (prefs.diagRecord) Diag.setRecording(this, true)

        updateStatus()
        AnnounceService.start(this)
    }

    private fun diagText(last: String) =
        "휴대폰에 있는 기록: 안 올린 것 ${Diag.pending(this).size}개 · 올린 것 ${Diag.sentCount(this)}개" + if (last.isNotEmpty()) "\n$last" else ""

    private fun isAccessibilityOn(): Boolean = AccessKeeper.isOn(this)

    private fun openAccessibility() {
        val code = AccessKeeper.readerCode(this)
        if (code != null && code < AccessKeeper.READER_VERSION) {
            accBtn.text = "받는 중…"
            Updater.installReader(this) { ok ->
                android.widget.Toast.makeText(this, if (ok) "설치 화면에서 '업데이트'를 누른 뒤, 접근성에서 다시 켜 주세요" else "받지 못했습니다. 인터넷을 확인하세요", android.widget.Toast.LENGTH_LONG).show()
                refresh()
            }
            return
        }
        if (!AccessKeeper.readerInstalled(this)) {
            // 차번호 인식 앱 받기 (설치 화면에서 '설치'만 누르면 됨)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AccessKeeper.READER_URL)))
            android.widget.Toast.makeText(this, "받은 파일을 열어 설치한 뒤, 접근성에서 '성열카 차번호 인식'을 켜 주세요", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (AccessKeeper.trySelfEnable(this)) { refresh(); return }
        try { startActivity(AccessKeeper.settingsIntent(this)) } catch (_: Exception) {
            android.widget.Toast.makeText(this, "설정 → 접근성 → 설치된 앱 → 성열카 차번호 인식 을 켜 주세요", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun askNotification() {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openTtsSettings() {
        try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
        catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }
}
