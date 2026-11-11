package com.sukwon.batteryguardian

import org.junit.Assert.*
import org.junit.Test

/** 보호 실패나 미디어 대상 부재를 사용자에게 완료로 오인시키지 않는 회귀 테스트다. */
class ProtectionPresentationTest {
    @Test fun noMediaTargetDoesNotClaimPlaybackWasStopped() {
        val result = ProtectionOutcome(true, true, false, false, "", mediaWasPresent = false)
        assertTrue(result.completed)
        assertTrue(protectionSummary(result).contains("재생 중인 지원 미디어 없음"))
        assertFalse(protectionSummary(result).contains("정지 확인"))
    }

    @Test fun acceptedHomeAndFailedLockIsPartial() {
        val result = ProtectionOutcome(true, false, false, false, "", mediaSelected = false)
        assertEquals("부분 실행", protectionResultKind(result))
        assertTrue(protectionSummary(result).contains("잠금 미확인"))
    }

    @Test fun mediaOnlyWithNoTargetIsNotCompleted() {
        val result = ProtectionOutcome(false, false, false, false, "", homeSelected = false,
            lockSelected = false, mediaWasPresent = false)
        assertEquals("실패", protectionResultKind(result))
    }

    @Test fun aCallIsDeferredEvenIfAnEarlierActionSucceeded() {
        val result = ProtectionOutcome(true, false, false, false, "", deferred = ProtectionDeferral("CALL", "통화 중"))
        assertEquals("보류", protectionResultKind(result))
        assertEquals("통화 중", protectionSummary(result))
    }

    @Test fun anOffScreenCountsWithoutAKeyguard() {
        val result = ProtectionOutcome(false, false, false, false, "", mediaSelected = false,
            homeSelected = false, screenOff = true)
        assertEquals("완료", protectionResultKind(result))
        assertEquals("화면 꺼짐 확인", protectionSummary(result))
    }
}
