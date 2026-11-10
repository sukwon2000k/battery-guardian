package com.sukwon.batteryguardian

import java.time.LocalDateTime

/** 체크박스에서 변경하는 보호 동작의 종류. 저장소에서 한 항목씩 안전하게 갱신한다. */
enum class ProtectionAction { MEDIA, HOME, LOCK }

/** 사용자가 정한 값과 마지막 실행 결과. 시간은 자정부터의 분 단위다. */
data class GuardianSettings(
    val enabled: Boolean = false,
    val startMinute: Int = 0,
    val endMinute: Int = 420,
    val threshold: Int = 20,
    val lastWindow: String = "",
    val lastResult: String = "아직 실행 기록이 없어요",
    val attemptWindow: String = "",
    val attemptCount: Int = 0,
    val lastAttemptMillis: Long = 0,
    val allDay: Boolean = false,
    val repeatAllowed: Boolean = false,
    val pauseMedia: Boolean = true,
    val goHome: Boolean = true,
    val lockScreen: Boolean = true,
    val repeatArmed: Boolean = true,
    val lastSuccessMillis: Long = 0,
    val lastDeferredKey: String = "",
    val lastVibrationMillis: Long = 0,
)

/** 순수 조건 판단 결과. 실제 휴대폰 동작 없이 테스트할 수 있다. */
data class Decision(val shouldProtect: Boolean, val message: String, val window: String = "")

/** 시간·잔량·충전·중복 실행을 판단한다. 시작은 포함하고 종료 시각은 제외한다. */
object ProtectionEvaluator {
    /** 설정과 기기 시각으로 현재 보호 구간의 시작 날짜를 반환한다. 구간 밖이면 null이다. */
    fun windowAt(s: GuardianSettings, now: LocalDateTime): String? {
        if (s.allDay) return now.toLocalDate().toString()
        if (s.startMinute == s.endMinute) return null
        val minute = now.hour * 60 + now.minute
        val overnight = s.startMinute > s.endMinute
        val inside = if (overnight) minute >= s.startMinute || minute < s.endMinute
            else minute >= s.startMinute && minute < s.endMinute
        if (!inside) return null
        return (if (overnight && minute < s.endMinute) now.toLocalDate().minusDays(1)
            else now.toLocalDate()).toString()
    }

    fun evaluate(s: GuardianSettings, now: LocalDateTime, battery: Int, plugged: Boolean): Decision {
        if (!s.enabled) return Decision(false, "자동 보호가 꺼져 있어요")
        if (!s.pauseMedia && !s.goHome && !s.lockScreen) return Decision(false, "보호 동작을 하나 이상 선택해주세요")
        if (!s.allDay && s.startMinute == s.endMinute) return Decision(false, "시작과 종료 시간을 다르게 정해주세요")
        val window = windowAt(s, now) ?: return Decision(false, "설정한 보호 시간 밖이에요")
        if (plugged) return Decision(false, "충전 연결 중이라 쉬고 있어요", window)
        if (battery !in 0..100) return Decision(false, "배터리 상태를 확인하고 있어요", window)
        // 하루 한 번은 기기의 달력 날짜 기준이다. 야간 구간의 시작 날짜와 구분한다.
        if (!s.repeatAllowed && s.lastWindow == now.toLocalDate().toString())
            return Decision(false, "오늘 보호를 완료했어요 · 내일 다시 지켜요", window)
        if (s.repeatAllowed && !s.repeatArmed)
            return Decision(false, "다시 앱을 사용하거나 미디어를 재생하면 보호를 준비해요", window)
        if (battery > s.threshold) return Decision(false, "배터리 ${s.threshold}% 이하에서 보호해요", window)
        return Decision(true, "보호 조건을 만족했어요", window)
    }
}
