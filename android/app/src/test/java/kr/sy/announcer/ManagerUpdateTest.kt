package kr.sy.announcer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerUpdateTest {
    @Test fun missingMalformedOrMismatchedDigestRejectsUpdate() {
        val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertTrue(ReleaseChecks.digestFromApi("sha256:$sha") == sha)
        for (invalid in listOf("", sha, "md5:$sha", "sha256:1234", "sha256:" + "z".repeat(64))) {
            assertTrue(ReleaseChecks.digestFromApi(invalid) == null)
        }
        val file = java.io.File.createTempFile("update", ".bin")
        try {
            file.writeText("abc")
            assertTrue(ReleaseChecks.matches(file, sha))
            file.appendText("x")
            assertFalse(ReleaseChecks.matches(file, sha))
        } finally { file.delete() }
    }

    @Test fun onlyCompletedNewIntakeCollapsesWindow() {
        assertTrue(newIntakeCompleted("✓ 12가3456 카호스 입고 등록 완료"))
        assertTrue(newIntakeCompleted("✓ 12가3456 카호스 입고 등록 완료 (전화번호 확인 필요)"))
        assertFalse(newIntakeCompleted("✓ 12가3456 카호스 정보 추가 완료"))
        assertFalse(newIntakeCompleted("카호스 입고 멈춤: 카호스 입고 등록 완료 확인 실패"))
        assertFalse(newIntakeCompleted("입고 등록 중"))
    }

    @Test fun noAutomaticInstallOnInteractiveScreenOrDuringWork() {
        assertFalse(Updates.canStart(true, true, true, false, false))
        assertFalse(Updates.canStart(true, true, false, false, true))
        assertFalse(Updates.canStart(true, true, true, true, false))
        assertFalse(Updates.canStart(true, false, false, false, false))
    }

    @Test fun automaticWhenIdleEvenWithLastScreenOfCarhos() {
        assertTrue(Updates.canStart(true, true, false, false, false))
        assertTrue(Updates.canStart(true, true, false, true, false))
    }

    @Test fun manualRespectsActiveJobsAndAllowsOptOut() {
        assertTrue(Updates.canStart(false, false, true, false, false))
        assertFalse(Updates.canStart(false, true, true, false, true))
        assertFalse(Updates.canStart(false, true, true, true, false))
    }
}
