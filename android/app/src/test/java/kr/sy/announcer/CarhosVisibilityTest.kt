package kr.sy.announcer

import kr.sy.announcer.CarhosVisibility.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** reader 19가 전달하는 패키지 전환만으로 검증한다. Android 런타임·실제 고객정보는 불필요하다. */
class CarhosVisibilityTest {
    private val manager = "kr.sy.announcer"
    private val carhos = "xyz.datium.hos"
    private val legacy = "com.hitchicar.client"
    private fun event(from: String, to: String, detected: String? = null) =
        CarhosVisibility.transition(from, to, detected, manager)

    @Test fun opensOnEmptyFirstScreenWithoutSavedVehicleOrApp() {
        assertEquals(Action.ENTER, event("", carhos))
        assertEquals(Action.ENTER, event(manager, carhos))
    }

    @Test fun refreshingTheSameAppDoesNotResetUserExpansion() {
        assertEquals(Action.REFRESH, event(carhos, carhos))
        assertEquals(Action.REFRESH, event(legacy, legacy, legacy))
    }

    @Test fun otherAppsHideThenCarhosOpensFolded() {
        for (pkg in listOf("com.android.launcher", "com.example.carhos.clone", "com.android.chrome",
            "com.kakao.talk", "com.android.systemui", "xyz.datium.hos.beta", "")) {
            assertEquals(Action.HIDE, event(carhos, pkg))
            assertEquals(Action.ENTER, event(pkg, carhos))
        }
    }

    @Test fun acceptsOnlyTheExactVerifiedLegacyPackage() {
        assertEquals(Action.ENTER, event("", legacy, legacy))
        assertEquals(Action.HIDE, event("", legacy))
        assertEquals(Action.HIDE, event("", legacy + ".other", legacy))
        assertEquals(Action.ENTER, event(legacy, carhos, legacy))
    }

    @Test fun olderRememberedTargetsMustStillBeCarhos() {
        assertFalse(CarhosVisibility.verifiedLegacy("com.android.chrome", "Chrome", "com.android.chrome"))
        assertFalse(CarhosVisibility.verifiedLegacy("com.example.carhos", "자동차 관리", "com.example.carhos"))
        assertFalse(CarhosVisibility.verifiedLegacy("com.example.maps", "카호스 여행 지도", null))
        assertTrue(CarhosVisibility.verifiedLegacy(legacy, "카호스", null))
        assertTrue(CarhosVisibility.verifiedLegacy(legacy, "카호스 정비", legacy))
    }

    @Test fun onlyTheManagerMayRetainTheCameraVehicle() {
        assertEquals(Action.CAMERA, event(carhos, manager))
        assertEquals(Action.HIDE, event(manager, "com.android.camera"))
        assertEquals(Action.ENTER, event(manager, carhos))
    }

    @Test fun keyboardEventsDoNotSwitchTheActiveApp() {
        assertEquals(Action.IGNORE, event(carhos, "com.google.android.inputmethod.latin"))
        assertEquals(Action.IGNORE, event(carhos, "com.samsung.android.honeyboard"))
    }
}
