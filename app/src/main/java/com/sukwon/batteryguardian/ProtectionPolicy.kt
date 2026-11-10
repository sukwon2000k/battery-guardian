package com.sukwon.batteryguardian

/** 재시도 가능 여부와 다음 시각. 한 구간 3회, 시도 사이 최소 60초로 반복 잠금을 제한한다. */
data class RetryDecision(val allowed: Boolean, val message: String = "", val nextAtMillis: Long? = null)

/** Android에 의존하지 않는 재시도 정책. 시도 이력은 재부팅 후에도 설정에 보존된다. */
object ProtectionPolicy {
    const val MAX_ATTEMPTS = 3
    const val COOLDOWN_MILLIS = 60_000L
    fun retry(s: GuardianSettings, window: String, nowMillis: Long): RetryDecision {
        if (s.repeatAllowed && s.lastSuccessMillis > 0 && nowMillis >= s.lastSuccessMillis &&
            nowMillis < s.lastSuccessMillis + COOLDOWN_MILLIS)
            return RetryDecision(false, "반복 보호 준비 중 · 최소 60초 간격", s.lastSuccessMillis + COOLDOWN_MILLIS)
        if (s.attemptWindow != window || s.attemptCount == 0) return RetryDecision(true)
        if (s.attemptCount >= MAX_ATTEMPTS) return RetryDecision(false, "자동 시도 3회 실패 · 테스트 메뉴에서 재시험 준비 필요")
        val next = s.lastAttemptMillis + COOLDOWN_MILLIS
        // 사용자가 시계를 뒤로 돌렸으면 횟수 제한은 유지하고 긴 대기는 피한다.
        if (nowMillis >= s.lastAttemptMillis && nowMillis < next)
            return RetryDecision(false, "실패 후 재시도 대기 중 · 최소 60초 간격", next)
        return RetryDecision(true)
    }
}

/** 홈 동작 결과·실제 화면 상태·지원 미디어 상태를 분리한 결과. 요청만으로 성공 처리하지 않는다. */
data class ProtectionOutcome(
    val homeAccepted: Boolean,
    val screenLocked: Boolean,
    val mediaStillPlaying: Boolean,
    val mediaCheckFailed: Boolean,
    val description: String,
    val mediaSelected: Boolean = true,
    val homeSelected: Boolean = true,
    val lockSelected: Boolean = true,
    val mediaWasPresent: Boolean = true,
    // 잠금 화면이 없는 기기도 정상적으로 화면이 꺼지면 배터리 보호 목표를 달성한 것으로 본다.
    val screenOff: Boolean = false,
    val deferred: ProtectionDeferral? = null,
) {
    val completed: Boolean get() = deferred == null && (mediaSelected || homeSelected || lockSelected) &&
        (!homeSelected || homeAccepted) && (!lockSelected || screenLocked || screenOff) &&
        (!mediaSelected || (!mediaStillPlaying && !mediaCheckFailed && (mediaWasPresent || homeSelected || lockSelected)))
}
