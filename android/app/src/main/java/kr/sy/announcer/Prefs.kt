package kr.sy.announcer

import android.content.Context
import kotlin.random.Random

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("sy", Context.MODE_PRIVATE)

    companion object {
        const val PORT = 8765
        const val DEF_DONE = "{차번호} 차량 고객님, 차량 정비가 완료되었습니다. 카운터로 와 주시기 바랍니다."
        const val DEF_PHOTO = "[성열카센터] 고객님의 {차번호} 차량 정비 사진입니다. 감사합니다."
        const val DEF_SMS = "[성열카센터] 고객님의 {차번호} 차량 정비가 완료되었습니다. 감사합니다."
        const val DEF_CHECK = "{차번호} 차량 고객님, 점검 결과를 안내해 드리겠습니다. 작업장으로 와 주시기 바랍니다."
    }

    var tplDone: String
        get() = sp.getString("tplDone", DEF_DONE) ?: DEF_DONE
        set(v) = sp.edit().putString("tplDone", v).apply()

    var tplCheck: String
        get() = sp.getString("tplCheck", DEF_CHECK) ?: DEF_CHECK
        set(v) = sp.edit().putString("tplCheck", v).apply()

    var repeat: Int
        get() = sp.getInt("repeat", 2)
        set(v) = sp.edit().putInt("repeat", v.coerceIn(1, 3)).apply()

    var rate: Float
        get() = sp.getFloat("rate", 1.0f)
        set(v) = sp.edit().putFloat("rate", v).apply()

    var chime: Boolean
        get() = sp.getBoolean("chime", true)
        set(v) = sp.edit().putBoolean("chime", v).apply()

    /** PC가 방송을 보낼 때 맞춰야 하는 4자리 연결 코드 (손님 와이파이에서 장난 방지) */
    val code: String
        get() {
            val c = sp.getString("code", null)
            if (c != null) return c
            val n = Random.nextInt(1000, 10000).toString()
            sp.edit().putString("code", n).apply()
            return n
        }

    /** 모든 앱 위에 항상 띄우기 (끄면 차번호가 보였던 앱에서만) */
    var allApps: Boolean
        get() = sp.getBoolean("allApps", false)
        set(v) = sp.edit().putBoolean("allApps", v).apply()

    /** 카호스 앱의 잠긴 '차량 제원' 칸 위에 공개 제원 덮어 보여 주기 */
    var showSpecs: Boolean
        get() = sp.getBoolean("showSpecs", true)
        set(v) = sp.edit().putBoolean("showSpecs", v).apply()

    /** 차번호가 감지된 앱 (카호스 앱) */
    var targetPkg: String?
        get() = sp.getString("targetPkg", null)
        set(v) = sp.edit().putString("targetPkg", v).apply()

    var overlayX: Int
        get() = sp.getInt("ox", 40)
        set(v) = sp.edit().putInt("ox", v).apply()

    var overlayY: Int
        get() = sp.getInt("oy", 200)
        set(v) = sp.edit().putInt("oy", v).apply()

    var overlayMin: Boolean
        get() = sp.getBoolean("omin", false)
        set(v) = sp.edit().putBoolean("omin", v).apply()

    /** 방송을 이 기기 스피커로 낼지(false), 다른 기기(태블릿)로 보낼지(true) */
    var forward: Boolean
        get() = sp.getBoolean("fwd", false)
        set(v) = sp.edit().putBoolean("fwd", v).apply()

    var forwardHost: String
        get() = sp.getString("fwdHost", "") ?: ""
        set(v) = sp.edit().putString("fwdHost", v.trim()).apply()

    var forwardCode: String
        get() = sp.getString("fwdCode", "") ?: ""
        set(v) = sp.edit().putString("fwdCode", v.trim()).apply()

    /** 완료 문자 문구 */
    var smsTemplate: String
        get() = sp.getString("smsTpl", DEF_SMS) ?: DEF_SMS
        set(v) = sp.edit().putString("smsTpl", v).apply()

    /** 태블릿이 기억하는 '전화·문자 담당 휴대폰' (휴대폰이 스스로 알려 옴) */
    var phoneHost: String
        get() = sp.getString("phHost", "") ?: ""
        set(v) = sp.edit().putString("phHost", v).apply()

    var phoneCode: String
        get() = sp.getString("phCode", "") ?: ""
        set(v) = sp.edit().putString("phCode", v).apply()

    var phoneSeen: Long
        get() = sp.getLong("phSeen", 0L)
        set(v) = sp.edit().putLong("phSeen", v).apply()

    // ───── 카호스 로그인 (사진 문자용, 이 휴대폰 앱 안에만 저장) ─────
    var carhosUser: String
        get() = sp.getString("chUser", "") ?: ""
        set(v) = sp.edit().putString("chUser", v).apply()
    var carhosPass: String
        get() = sp.getString("chPass", "") ?: ""
        set(v) = sp.edit().putString("chPass", v).apply()
    var carhosAccess: String
        get() = sp.getString("chAcc", "") ?: ""
        set(v) = sp.edit().putString("chAcc", v).apply()
    var carhosRefresh: String
        get() = sp.getString("chRef", "") ?: ""
        set(v) = sp.edit().putString("chRef", v).apply()
    var carhosShop: Long
        get() = sp.getLong("chShop", 0L)
        set(v) = sp.edit().putLong("chShop", v).apply()

    /** 정비 사진 문자 문구 */
    var photoTemplate: String
        get() = sp.getString("photoTpl", DEF_PHOTO) ?: DEF_PHOTO
        set(v) = sp.edit().putString("photoTpl", v).apply()

    // ───── 카호스 화면 기록 (입고 자동화 문제 해결용) ─────
    /** 기록을 올릴 GitHub 비공개 저장소 (예: dirhadl1212/sy-carhos-dumps) */
    var diagRepo: String
        get() = sp.getString("diagRepo", "dirhadl1212/sy-carhos-dumps") ?: ""
        set(v) = sp.edit().putString("diagRepo", v.trim()).apply()
    /** GitHub 토큰 (그 저장소 Contents 쓰기 권한만) */
    var diagToken: String
        get() = sp.getString("diagToken", "") ?: ""
        set(v) = sp.edit().putString("diagToken", v.trim()).apply()
    var diagRecord: Boolean
        get() = sp.getBoolean("diagRec", false)
        set(v) = sp.edit().putBoolean("diagRec", v).apply()
    var diagStatus: String
        get() = sp.getString("diagSt", "") ?: ""
        set(v) = sp.edit().putString("diagSt", v).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("luc", 0L)
        set(v) = sp.edit().putLong("luc", v).apply()

    var updateStatus: String
        get() = sp.getString("ust", "") ?: ""
        set(v) = sp.edit().putString("ust", v).apply()
}
