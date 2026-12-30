package kr.sy.announcer

import org.junit.Assert.*
import org.junit.Test

class IntakeHandoffTest {
    private val carhos = "xyz.datium.hos"

    @Test fun cameraReturnsToUnderlyingCarhos() {
        assertTrue(IntakeHandoff.proceed(carhos, true) { error("카호스 재실행") })
    }

    @Test fun directEntryRequestsAForegroundWindowOnce() {
        var launches = 0
        assertTrue(IntakeHandoff.proceed(carhos, false) { launches++; true })
        assertEquals(1, launches)
        assertFalse(IntakeHandoff.proceed(carhos, false) { false })
    }

    @Test fun otherAppsAreNotLaunched() {
        for (overlay in listOf(false, true))
            assertFalse(IntakeHandoff.proceed("test.other", overlay) { error("대상 앱이 다름") })
    }

    @Test fun checkBeforeRetryWhenWriteIsUncertain() {
        assertTrue(IntakeHandoff.failureNote("입고 멈춤: 등록 버튼을 눌렀습니다").contains("지금 정비"))
        assertEquals("등록 전 중단 · 화면 확인", IntakeHandoff.failureNote("입고 멈춤: 등록 전 중단 · 화면 확인"))
        assertEquals(20L, AccessKeeper.READER_VERSION)
    }
}
