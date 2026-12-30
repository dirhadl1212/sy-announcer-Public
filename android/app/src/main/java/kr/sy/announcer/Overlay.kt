package kr.sy.announcer

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** 카호스 앱 위에 떠 있는 안내방송 창 */
@SuppressLint("ClickableViewAccessibility", "SetTextI18n")
class Overlay(private val svc: PlateService, private val prefs: Prefs) {

    private val INK = Color.parseColor("#1D2733")
    private val SUB = Color.parseColor("#5B6773")
    private val BLUE = Color.parseColor("#1C58BB")
    private val wm = requireNotNull(svc.getSystemService(WindowManager::class.java))
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, svc.resources.displayMetrics).toInt()
    private fun round(color: Int, r: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke > 0) setStroke(dp(stroke.toFloat()), strokeColor)
    }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = prefs.overlayX
        y = prefs.overlayY
    }

    private val root = object : LinearLayout(svc) {
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
            super.onConfigurationChanged(newConfig)
            post { resize() }
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        background = round(Color.parseColor("#F6F7F4"), 12f, 1, Color.parseColor("#C9CFC8"))
        elevation = dp(10f).toFloat()
        clipToOutline = true
    }
    private val title = TextView(svc).apply {
        text = "성열카 매니저"; setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
        maxLines = 1
        gravity = Gravity.CENTER_VERTICAL
        setHorizontallyScrolling(false)
        setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, TypedValue.COMPLEX_UNIT_SP)
        layoutParams = LinearLayout.LayoutParams(0, dp(48f), 1f)
    }
    private val minBtn = TextView(svc).apply {
        text = "–"; setTextColor(Color.parseColor("#CFD6DD")); textSize = 20f; gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(dp(44f), dp(48f))
    }
    private val header = LinearLayout(svc).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12f), 0, 0, 0)
        addView(ImageView(svc).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(25f), dp(25f)).apply { rightMargin = dp(8f) })
        addView(title)
        addView(minBtn)
    }
    private val plateView = TextView(svc).apply {
        gravity = Gravity.CENTER; setTextColor(INK); textSize = 30f; setTypeface(typeface, Typeface.BOLD)
        background = round(Color.WHITE, 7f, 2, INK)
        setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
    }
    private val srcView = TextView(svc).apply { textSize = 12.5f; setTextColor(SUB); setPadding(dp(2f), dp(6f), 0, dp(4f)) }
    private val chipRow = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL }
    private val chipScroll = HorizontalScrollView(svc).apply { isHorizontalScrollBarEnabled = false; addView(chipRow) }
    private val autoBtn = TextView(svc).apply {
        text = "자동 인식으로"; textSize = 12.5f; setTextColor(Color.parseColor("#1F5FA8")); setPadding(dp(2f), 0, 0, dp(4f))
    }
    private fun bigButton(label: String, color: Int) = Button(svc).apply {
        text = label; textSize = 16f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
        isAllCaps = false; stateListAnimator = null
        background = round(color, 9f)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(8f) }
    }
    private val doneBtn = bigButton("정비 완료 호출", Color.parseColor("#1F7A4D"))
    private val checkBtn = bigButton("작업장 호출 (점검 안내)", Color.parseColor("#B35C00"))
    // 정비 사진 문자: 어느 기기에서 눌러도 휴대폰(카호스 로그인·문자 발송 담당)에서 나감
    private val photoBtn = bigButton("📷 정비 사진 문자", Color.parseColor("#1F5FA8"))
    // 휴대폰: 카메라 하나 (입고 사진은 카호스 자동 입고, 그 밖은 정비 사진으로 이 차에 저장) — 사진 문자 버튼과 한 줄
    private val camBtn = bigButton("📸 카메라", Color.parseColor("#0B7285"))
    private val photoRow = LinearLayout(svc).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }
    // 못 받은 손님 +1: 차번호와 상관없이 개수만 셈 (기록은 휴대폰 도우미)
    private val missBtn = Button(svc).apply {
        text = "못 받은 손님 +1"; textSize = 14f; setTextColor(Color.parseColor("#D9480F")); setTypeface(typeface, Typeface.BOLD)
        isAllCaps = false; stateListAnimator = null
        background = round(Color.WHITE, 9f, 2, Color.parseColor("#D9480F"))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44f)).apply { topMargin = dp(8f) }
    }
    private val stopBtn = Button(svc).apply {
        text = "방송 멈추기"; textSize = 14f; setTextColor(Color.parseColor("#B3261E")); isAllCaps = false; stateListAnimator = null
        background = round(Color.WHITE, 9f, 2, Color.parseColor("#B3261E"))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44f)).apply { topMargin = dp(8f) }
        visibility = View.GONE
    }
    // 고객 전화번호 줄: 번호 + [전화] [완료 문자]
    private val phoneView = TextView(svc).apply {
        textSize = 16f; setTextColor(INK); setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    private fun smallButton(label: String, color: Int) = Button(svc).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE); isAllCaps = false; stateListAnimator = null
        minWidth = 0; minimumWidth = 0; setPadding(dp(10f), 0, dp(10f), 0)
        background = round(color, 7f)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38f)).apply { leftMargin = dp(6f) }
    }
    private val callBtn = smallButton("📞 전화", Color.parseColor("#1F5FA8"))
    private val smsBtn = smallButton("완료 문자", Color.parseColor("#5B6773"))

    private val phoneRow = LinearLayout(svc).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10f), dp(6f), dp(6f), dp(6f))
        background = round(Color.WHITE, 8f, 1, Color.parseColor("#C9CFC8"))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) }
        addView(phoneView); addView(callBtn); addView(smsBtn)
        visibility = View.GONE
    }
    private val logView = TextView(svc).apply { textSize = 12.5f; setTextColor(SUB); setPadding(0, dp(8f), 0, 0) }
    private val body = LinearLayout(svc).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14f), dp(14f), dp(14f), dp(12f))
        addView(plateView); addView(srcView); addView(autoBtn); addView(chipScroll); addView(phoneRow)
        addView(doneBtn); addView(checkBtn); addView(photoRow); addView(missBtn); addView(stopBtn); addView(logView)
    }

    private val scroll = object : ScrollView(svc) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxHeight = (svc.resources.displayMetrics.heightPixels - dp(136f)).coerceAtLeast(dp(48f))
            val limit = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED) maxHeight
                else minOf(maxHeight, View.MeasureSpec.getSize(heightMeasureSpec))
            super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
        }
    }.apply { addView(body) }

    private var permissionWarned = false
    private var attached = false
    private var visible = false
    private var shownPlate: String? = "\u0000"
    private var currentPlate: String? = null

    private val statusListener: (String, Boolean) -> Unit = { msg, speaking ->
        logView.text = msg
        doneBtn.alpha = if (speaking) 0.45f else 1f
        checkBtn.alpha = if (speaking) 0.45f else 1f
        doneBtn.isEnabled = !speaking
        checkBtn.isEnabled = !speaking
        stopBtn.visibility = if (speaking) View.VISIBLE else View.GONE
    }

    init {
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> constrain() }
        // 창은 처음 뜰 때 항상 최소화(제목줄만) — 펼치려면 제목줄/+ 누름
        prefs.overlayMin = true
        applyMin()

        doneBtn.setOnClickListener { svc.announce("done") }
        checkBtn.setOnClickListener { svc.announce("check") }
        callBtn.setOnClickListener { svc.callCustomer() }
        smsBtn.setOnClickListener { svc.smsCustomer() }
        photoBtn.setOnClickListener { svc.photoCustomer() }
        camBtn.setOnClickListener { CaptureActivity.open(svc) }
        // 카메라가 있는 기기(휴대폰·태블릿 모두): [📸 카메라][📷 사진 문자] 한 줄
        photoRow.removeAllViews()
        if (svc.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)) {
            camBtn.layoutParams = LinearLayout.LayoutParams(0, dp(52f), 1f).apply { topMargin = dp(8f); rightMargin = dp(6f) }
            photoBtn.layoutParams = LinearLayout.LayoutParams(0, dp(52f), 1f).apply { topMargin = dp(8f) }
            photoBtn.text = "📷 사진 문자"
            photoRow.addView(camBtn)
        }
        photoRow.addView(photoBtn)
        missBtn.setOnClickListener {
            logView.text = "못 받은 손님 기록 중…"
            Contact.missed(svc)
        }
        stopBtn.setOnClickListener { Announcer.get(svc).stop() }
        autoBtn.setOnClickListener { svc.backToAuto() }
        minBtn.setOnClickListener { toggle() }
        header.setOnClickListener { toggle() }
        bindDrag()
        Status.add(statusListener)
    }

    fun collapse() {
        if (!prefs.overlayMin) {
            prefs.overlayMin = true
            applyMin()
        }
    }

    private fun toggle() {
        prefs.overlayMin = !prefs.overlayMin
        applyMin()
    }

    private fun applyMin() {
        val small = prefs.overlayMin
        scroll.visibility = if (small) View.GONE else View.VISIBLE
        if (small) scroll.scrollTo(0, 0)
        minBtn.text = if (small) "+" else "–"
        minBtn.contentDescription = if (small) "펼치기" else "접기"
        minBtn.setTextColor(if (small) BLUE else Color.WHITE)
        title.setTextColor(if (small) INK else Color.WHITE)
        root.background = round(Color.WHITE, if (small) 25f else 14f, 1, BLUE)
        root.setPadding(dp(1f), dp(1f), dp(1f), dp(1f))
        header.setBackgroundColor(if (small) Color.WHITE else BLUE)
        updateTitle()
        resize()
    }

    private fun updateTitle() {
        val p = currentPlate
        title.text = if (prefs.overlayMin && p != null) Plates.pretty(p) else "성열카 매니저"
        header.contentDescription = "${title.text}, ${minBtn.contentDescription}"
    }

    private fun resize() {
        val metrics = svc.resources.displayMetrics
        params.width = minOf(dp(if (prefs.overlayMin) 192f else 302f), (metrics.widthPixels - dp(8f)).coerceAtLeast(1))
        params.x = prefs.overlayX
        params.y = prefs.overlayY
        constrain(true)
    }

    private fun constrain(force: Boolean = false) {
        val metrics = svc.resources.displayMetrics
        val height = if (prefs.overlayMin) dp(50f) else maxOf(root.height, dp(50f))
        val x = params.x.coerceIn(0, (metrics.widthPixels - params.width).coerceAtLeast(0))
        val y = params.y.coerceIn(0, (metrics.heightPixels - height - dp(72f)).coerceAtLeast(0))
        if (force || x != params.x || y != params.y) {
            params.x = x
            params.y = y
            if (attached) try { wm.updateViewLayout(root, params) } catch (_: Exception) { detach() }
        }
    }

    private fun bindDrag() {
        var sx = 0f; var sy = 0f; var px = 0; var py = 0; var moved = false
        header.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; px = params.x; py = params.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    if (moved && attached) {
                        params.x = (px + dx).toInt().coerceAtLeast(0)
                        params.y = (py + dy).toInt().coerceAtLeast(0)
                        constrain(true)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) { prefs.overlayX = params.x; prefs.overlayY = params.y }
                    else header.performClick()
                    true
                }
                else -> false
            }
        }
    }

    fun show() {
        if (!android.provider.Settings.canDrawOverlays(svc)) {
            if (attached) detach()
            if (!permissionWarned) {
                permissionWarned = true
                runCatching { AccessKeeper.ensureOverlay(svc) }
            }
            return
        }
        permissionWarned = false
        if (!visible) collapse()
        if (!attached) {
            resize()
            try { wm.addView(root, params); attached = true } catch (_: Exception) { return }
        }
        if (!visible) { root.visibility = View.VISIBLE; visible = true }
    }

    fun hide() {
        if (attached && visible) { root.visibility = View.GONE; visible = false }
    }

    fun remove() {
        Status.remove(statusListener)
        detach()
    }

    private fun detach() {
        hide()
        if (attached) try { wm.removeView(root) } catch (_: Exception) {}
        attached = false
    }

    fun update(plate: String?, src: String, candidates: List<String>, manual: Boolean, phone: String?) {
        currentPlate = plate
        // 차번호만 있으면 전화·문자 버튼은 항상 보임 (번호가 화면에 없으면 휴대폰 연락처에서 찾음)
        if (plate != null) {
            phoneView.text = if (phone != null) Phones.pretty(phone) else "연락처에서 찾기"
            phoneView.setTextColor(if (phone != null) INK else SUB)
            phoneRow.visibility = View.VISIBLE
        } else phoneRow.visibility = View.GONE
        if (plate != shownPlate) {
            shownPlate = plate
            if (plate == null) {
                plateView.text = "차번호 없음"; plateView.textSize = 18f; plateView.setTextColor(Color.parseColor("#97A1AA"))
            } else {
                plateView.text = Plates.pretty(plate); plateView.textSize = 30f; plateView.setTextColor(INK)
                plateView.setBackgroundColor(Color.parseColor("#FFEAA0"))
                plateView.postDelayed({ plateView.background = round(Color.WHITE, 7f, 2, INK) }, 600)
            }
        }
        srcView.text = src
        autoBtn.visibility = if (manual) View.VISIBLE else View.GONE

        chipRow.removeAllViews()
        if (candidates.size > 1) {
            chipScroll.visibility = View.VISIBLE
            for (c in candidates) {
                val on = c == plate
                chipRow.addView(TextView(svc).apply {
                    text = Plates.pretty(c); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (on) Color.WHITE else INK)
                    background = round(if (on) INK else Color.WHITE, 5f, 2, INK)
                    setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(6f); bottomMargin = dp(4f) }
                    setOnClickListener { svc.chooseManual(c) }
                })
            }
        } else {
            chipScroll.visibility = View.GONE
        }
        updateTitle()
    }
}
