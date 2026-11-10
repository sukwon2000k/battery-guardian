package com.sukwon.batteryguardian

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.Instant

/** 실패·부분 실행과 완료를 구분하고, 재시도 제한 및 실제 시간대 차이를 검증한다. */
class ProtectionPolicyTest {
    @Test fun failedAttemptDoesNotConsumeCompletedWindow() {
        val s = GuardianSettings(enabled = true, startMinute = 1140, attemptWindow = "2026-11-09",
            attemptCount = 1, lastAttemptMillis = 1000)
        assertTrue(ProtectionEvaluator.evaluate(s, LocalDateTime.parse("2026-11-09T19:10"), 15, false).shouldProtect)
        assertFalse(ProtectionPolicy.retry(s, "2026-11-09", 60_999).allowed)
        assertTrue(ProtectionPolicy.retry(s, "2026-11-09", 61_000).allowed)
    }
    @Test fun threeAttemptsStopUntilNewWindow() {
        val s = GuardianSettings(attemptWindow = "2026-11-09", attemptCount = 3, lastAttemptMillis = 1000)
        assertFalse(ProtectionPolicy.retry(s, "2026-11-09", 99_000).allowed)
        assertNull(ProtectionPolicy.retry(s, "2026-11-09", 99_000).nextAtMillis)
        assertTrue(ProtectionPolicy.retry(s, "2026-11-10", 99_000).allowed)
    }
    @Test fun acceptedRequestsAreNotEnoughToCountAsCompletion() {
        val pending = ProtectionOutcome(true, false, false, false, "잠금 요청만 수락")
        assertFalse(pending.completed)
        assertFalse(pending.copy(screenLocked = true, mediaStillPlaying = true).completed)
        assertFalse(pending.copy(screenLocked = true, mediaCheckFailed = true).completed)
        assertFalse(pending.copy(screenLocked = true, homeAccepted = false).completed)
        assertTrue(pending.copy(screenLocked = true).completed)
    }
    @Test fun emulatorTimezoneCanExplainDifferentDecisions() {
        val instant = Instant.parse("2026-11-09T10:13:00Z")
        val s = GuardianSettings(enabled = true, startMinute = 1140, endMinute = 420)
        val utc = LocalDateTime.ofInstant(instant, ZoneId.of("UTC"))
        val korea = LocalDateTime.ofInstant(instant, ZoneId.of("Asia/Seoul"))
        assertFalse(ProtectionEvaluator.evaluate(s, utc, 15, false).shouldProtect)
        assertTrue(ProtectionEvaluator.evaluate(s, korea, 15, false).shouldProtect)
    }
    @Test fun nineteenToSevenSharesNightAcrossMidnight() {
        val s = GuardianSettings(enabled = true, startMinute = 1140, endMinute = 420)
        assertEquals("2026-11-09", ProtectionEvaluator.windowAt(s, LocalDateTime.parse("2026-11-10T06:59")))
        assertNull(ProtectionEvaluator.windowAt(s, LocalDateTime.parse("2026-11-10T07:00")))
    }
    @Test fun movingClockBackDoesNotBypassAttemptLimit() {
        val s = GuardianSettings(attemptWindow = "night", attemptCount = 3, lastAttemptMillis = 10000)
        assertFalse(ProtectionPolicy.retry(s, "night", 1000).allowed)
        assertTrue(ProtectionPolicy.retry(s.copy(attemptCount = 1), "night", 1000).allowed)
    }

    @Test fun displayOffWithoutKeyguardIsCompletedButRequestAloneIsNot() {
        val outcome = ProtectionOutcome(false, false, false, false, "잠금 없음 기기의 화면 꺼짐",
            mediaSelected = false, homeSelected = false, lockSelected = true, screenOff = true)
        assertTrue(outcome.completed)
        assertFalse(outcome.copy(screenOff = false).completed)
    }

    @Test fun displayOffDoesNotHideMediaFailure() {
        val outcome = ProtectionOutcome(true, false, false, false, "화면 꺼짐", screenOff = true)
        assertTrue(outcome.completed)
        assertFalse(outcome.copy(mediaStillPlaying = true).completed)
        assertFalse(outcome.copy(mediaCheckFailed = true).completed)
        assertFalse(outcome.copy(homeAccepted = false).completed)
    }
}
