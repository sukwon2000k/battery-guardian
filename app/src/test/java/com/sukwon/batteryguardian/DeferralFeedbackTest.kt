package com.sukwon.batteryguardian

import org.junit.Assert.*
import org.junit.Test

/** 보류와 실패 구분, 같은 원인의 진동 반복 억제, 재시작에도 유지되는 시간 제한을 검증한다. */
class DeferralFeedbackTest {
    @Test fun firstDeferralNotifiesButSameEpisodeDoesNotRepeat() {
        assertTrue(DeferralFeedbackPolicy.shouldVibrate("", "CALL", 0, 1000))
        assertFalse(DeferralFeedbackPolicy.shouldVibrate("CALL", "CALL", 1000, 999_000))
    }
    @Test fun reasonChangeDoesNotBypassFiveMinuteInterval() {
        assertFalse(DeferralFeedbackPolicy.shouldVibrate("CALL", "ALARM", 1000, 300_999))
        assertTrue(DeferralFeedbackPolicy.shouldVibrate("CALL", "ALARM", 1000, 301_000))
    }
    @Test fun resolvedThenNewEpisodeCanNotifyAfterInterval() {
        assertFalse(DeferralFeedbackPolicy.shouldVibrate("", "CALL", 1000, 2000))
        assertTrue(DeferralFeedbackPolicy.shouldVibrate("", "CALL", 1000, 301_000))
        assertFalse(DeferralFeedbackPolicy.shouldVibrate("", "CALL", 1000, 500))
        assertFalse(DeferralFeedbackPolicy.shouldVibrate("", "", 0, 1000))
    }
    @Test fun deferralNeverConsumesSuccessfulCompletion() {
        val outcome = ProtectionOutcome(true, true, false, false, "통화 보류",
            screenOff = true, deferred = ProtectionDeferral("CALL", "통화 중이라 보호를 기다리고 있어요"))
        assertFalse(outcome.completed)
        assertTrue(outcome.copy(deferred = null).completed)
    }
}
