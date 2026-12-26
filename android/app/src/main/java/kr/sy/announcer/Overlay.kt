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
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** 카호스 앱 위에 떠 있는 안내방송 창 */
@SuppressLint("ClickableViewAccessibility", "SetTextI18n")
class Overlay(private val svc: PlateService, private val prefs: Prefs) {

    private val INK = Color.parseColor("#1D2733")
    private val SUB = Color.parseColor("#5B6773")
    private val wm = svc.getSystemService(WindowManager::class.java)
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

    private val root = LinearLayout(svc).apply {
        orientation = LinearLayout.VERTICAL
        background = round(Color.parseColor("#F6F7F4"), 12f, 1, Color.parseColor("#C9CFC8"))
        elevation = dp(10f).toFloat()
        clipToOutline = true
    }
    private val title = TextView(svc).apply {
        text = "성열카 매니저"; setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    private val minBtn = TextView(svc).apply {
        text = "–"; setTextColor(Color.parseColor("#CFD6DD")); textSize = 20f; gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(40f), dp(36f))
    }
    private val header = LinearLayout(svc).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14f), dp(4f), dp(4f), dp(4f))
        background = round(INK, 0f)
        addView(title); addView(minBtn)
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
        layoutParams = LinearLayout.LayoutParams(dp(280f), LinearLayout.LayoutParams.WRAP_CONTENT)
        addView(plateView); addView(srcView); addView(autoBtn); addView(chipScroll); addView(phoneRow)
        addView(doneBtn); addView(checkBtn); addView(photoRow); addView(missBtn); addView(stopBtn); addView(logView)
    }

    private var attached = false
    private var visible = false
    private var shownPlate: String? = "\u0000"
    private var currentPlate: String? = null

    // ── 카호스 앱의 잠긴 '차량 제원' 칸 위에 겹쳐 띄우는 패널 (원래 화면은 안 건드리고 값만 덮음) ──
    // 터치는 통과시켜 카호스 조작을 막지 않음(FLAG_NOT_TOUCHABLE).
    private val specParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    // 값 칸(가리개 박스) 전체를 불투명 흰색으로 덮어 잠금 안내를 가리고, 그 위에 값을 라벨 줄 높이에 맞춰 놓음.
    private val specRoot = android.widget.FrameLayout(svc).apply { setBackgroundColor(Color.WHITE) }
    private var specAttached = false
    private var specShownKey: String? = null

    /**
     * 카호스 앱 제원칸 덮기 (PC와 동일 원칙: 라벨은 카호스 원본, 값만 값칸에).
     * box=[left,top,right,bottom] 값칸 가리개 영역. values[i] 는 라벨 줄 top=tops[i], bottom=bottoms[i] 에 맞춰 놓음.
     */
    fun showSpec(box: IntArray, values: List<String>, tops: IntArray, bottoms: IntArray) {
        if (values.isEmpty() || box.size < 4) { hideSpec(); return }
        if (!android.provider.Settings.canDrawOverlays(svc)) return
        val w = (box[2] - box[0]).coerceAtLeast(dp(80f))
        val h = (box[3] - box[1]).coerceAtLeast(dp(40f))
        val key = "${box.joinToString(",")}|" + values.indices.joinToString("|") { "${values[it]}@${tops.getOrElse(it){0}}" }
        if (specAttached && key == specShownKey && specRoot.visibility == View.VISIBLE) return
        specShownKey = key

        specRoot.removeAllViews()
        val pad = dp(10f)
        for (i in values.indices) {
            val top = (tops.getOrElse(i) { box[1] } - box[1]).coerceAtLeast(0)
            val rowH = (bottoms.getOrElse(i) { tops.getOrElse(i) { 0 } + dp(18f) } - tops.getOrElse(i) { 0 }).coerceAtLeast(dp(16f))
            val tv = TextView(svc).apply {
                text = values[i]; textSize = 13.5f; setTextColor(Color.parseColor("#1D6FB8")); setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL; maxLines = 2
            }
            specRoot.addView(tv, android.widget.FrameLayout.LayoutParams(w - pad - dp(6f), rowH).apply {
                leftMargin = pad; topMargin = top
            })
        }
        // 출처 꼬리표 (박스 아래쪽)
        specRoot.addView(TextView(svc).apply {
            text = "※ 성열카 매니저 · 공개 제원"; textSize = 10f; setTextColor(Color.parseColor("#9AA3AD"))
        }, android.widget.FrameLayout.LayoutParams(w - pad, dp(16f)).apply {
            leftMargin = pad; topMargin = (h - dp(18f)).coerceAtLeast(dp(2f))
        })

        specParams.x = box[0]
        specParams.y = box[1]
        specParams.width = w
        specParams.height = h
        try {
            if (!specAttached) { wm.addView(specRoot, specParams); specAttached = true }
            else wm.updateViewLayout(specRoot, specParams)
            specRoot.visibility = View.VISIBLE
        } catch (_: Exception) {}
    }

    fun hideSpec() {
        specShownKey = null
        if (specAttached && specRoot.visibility != View.GONE) specRoot.visibility = View.GONE
    }

    private val statusListener: (String, Boolean) -> Unit = { msg, speaking ->
        logView.text = msg
        doneBtn.alpha = if (speaking) 0.45f else 1f
        checkBtn.alpha = if (speaking) 0.45f else 1f
        doneBtn.isEnabled = !speaking
        checkBtn.isEnabled = !speaking
        stopBtn.visibility = if (speaking) View.VISIBLE else View.GONE
    }

    init {
        root.addView(header, LinearLayout.LayoutParams(dp(280f), LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(body)
        // 창은 처음 뜰 때 항상 최소화(제목줄만) — 펼치려면 제목줄/+ 누름
        prefs.overlayMin = true
        applyMin()

        doneBtn.setOnClickListener { svc.announce("done") }
        checkBtn.setOnClickListener { svc.announce("check") }
        callBtn.setOnClickListener { svc.callCustomer() }
        smsBtn.setOnClickListener { svc.smsCustomer() }
        photoBtn.setOnClickListener { svc.photoCustomer() }
        camBtn.setOnClickListener { CaptureActivity.open(svc) }
        // 휴대폰: [📸 카메라][📷 사진 문자] 한 줄, 태블릿: 사진 문자만
        photoRow.removeAllViews()
        if (Contact.isPhone(svc)) {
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
        minBtn.setOnClickListener {
            prefs.overlayMin = !prefs.overlayMin
            applyMin()
        }
        bindDrag()
        Status.add(statusListener)
    }

    private fun applyMin() {
        body.visibility = if (prefs.overlayMin) View.GONE else View.VISIBLE
        minBtn.text = if (prefs.overlayMin) "+" else "–"
        updateTitle()
    }

    private fun updateTitle() {
        val p = currentPlate
        title.text = if (prefs.overlayMin && p != null) "${Plates.pretty(p)}" else "성열카 매니저"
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
                        wm.updateViewLayout(root, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) { prefs.overlayX = params.x; prefs.overlayY = params.y }
                    else { prefs.overlayMin = !prefs.overlayMin; applyMin() }
                    true
                }
                else -> false
            }
        }
    }

    fun show() {
        if (!attached) {
            // '다른 앱 위에 표시' 허용이 있어야 띄울 수 있음
            if (!android.provider.Settings.canDrawOverlays(svc)) { AccessKeeper.ensureOverlay(svc); return }
            try { wm.addView(root, params); attached = true } catch (_: Exception) { return }
        }
        if (!visible) { root.visibility = View.VISIBLE; visible = true }
    }

    fun hide() {
        if (attached && visible) { root.visibility = View.GONE; visible = false }
    }

    fun remove() {
        Status.remove(statusListener)
        if (attached) try { wm.removeView(root) } catch (_: Exception) {}
        attached = false
        if (specAttached) try { wm.removeView(specRoot) } catch (_: Exception) {}
        specAttached = false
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
