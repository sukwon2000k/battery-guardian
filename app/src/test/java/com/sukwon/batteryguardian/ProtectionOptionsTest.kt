package com.sukwon.batteryguardian

import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

/** 24시간·횟수·보호 동작 조합의 경계를 실제 Kotlin 판단기로 검증한다. */
class ProtectionOptionsTest {
    private val now = LocalDateTime.parse("2026-11-09T13:30")
    @Test fun allDayIgnoresTimeRangeButKeepsBatteryChargingAndEnabledConditions() {
        val s = GuardianSettings(enabled = true, allDay = true, startMinute = 0, endMinute = 0)
        assertTrue(ProtectionEvaluator.evaluate(s, now, 15, false).shouldProtect)
        assertFalse(ProtectionEvaluator.evaluate(s, now, 90, false).shouldProtect)
        assertFalse(ProtectionEvaluator.evaluate(s, now, 15, true).shouldProtect)
        assertFalse(ProtectionEvaluator.evaluate(s.copy(enabled = false), now, 15, false).shouldProtect)
    }
    @Test fun onceDailyAndRepeatModeDiffer() {
        val s = GuardianSettings(enabled = true, allDay = true, lastWindow = "2026-11-09")
        assertFalse(ProtectionEvaluator.evaluate(s, now, 15, false).shouldProtect)
        assertTrue(ProtectionEvaluator.evaluate(s.copy(repeatAllowed = true), now, 15, false).shouldProtect)
        assertFalse(ProtectionEvaluator.evaluate(s.copy(repeatAllowed = true, repeatArmed = false), now, 15, false).shouldProtect)
        assertTrue(ProtectionEvaluator.evaluate(s, now.plusDays(1), 15, false).shouldProtect)
    }
    @Test fun repeatCooldownSurvivesSuccessfulCycle() {
        val s = GuardianSettings(repeatAllowed = true, lastSuccessMillis = 1000)
        assertFalse(ProtectionPolicy.retry(s, "window", 60_999).allowed)
        assertTrue(ProtectionPolicy.retry(s, "window", 61_000).allowed)
    }
    @Test fun onlySelectedActionsDetermineCompletionForAllSevenCombinations() {
        for (bits in 1..7) {
            val media = bits and 1 != 0
            val home = bits and 2 != 0
            val lock = bits and 4 != 0
            val result = ProtectionOutcome(home, lock, false, false, "선택 동작 결과", media, home, lock, true)
            assertTrue("combination $bits", result.completed)
            if (media) assertFalse(result.copy(mediaStillPlaying = true).completed)
            if (home) assertFalse(result.copy(homeAccepted = false).completed)
            if (lock) assertFalse(result.copy(screenLocked = false).completed)
        }
    }
    @Test fun noActionAndMediaOnlyWithoutTargetAreNotSuccess() {
        val s = GuardianSettings(enabled = true, allDay = true, pauseMedia = false, goHome = false, lockScreen = false)
        assertFalse(ProtectionEvaluator.evaluate(s, now, 15, false).shouldProtect)
        assertFalse(ProtectionOutcome(false, false, false, false, "대상 없음", true, false, false, false).completed)
        assertFalse(ProtectionOutcome(false, false, false, false, "선택 없음", false, false, false, false).completed)
    }
}
