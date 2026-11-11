package com.sukwon.batteryguardian

/** 기기 안에만 보관하는 실행 기록. 입력은 시각·종류·요약·기술 로그이며 계정 정보는 없다. */
data class ProtectionHistoryEntry(val atMillis: Long, val kind: String, val summary: String, val detail: String)

/** 확인된 동작 결과만 요약한다. 홈 요청 수락을 다른 앱 강제 종료로 표현하지 않는다. */
fun protectionSummary(outcome: ProtectionOutcome): String {
    outcome.deferred?.let { return it.message }
    val actions = mutableListOf<String>()
    if (outcome.mediaSelected) actions += when {
        outcome.mediaCheckFailed -> "미디어 확인 실패"
        outcome.mediaStillPlaying -> "미디어 재생 지속"
        !outcome.mediaWasPresent -> "재생 중인 지원 미디어 없음"
        else -> "지원 미디어 정지 확인"
    }
    if (outcome.homeSelected) actions += if (outcome.homeAccepted) "홈 요청 수락/이미 잠김" else "홈 이동 요청 실패"
    if (outcome.lockSelected) actions += when {
        outcome.screenOff -> "화면 꺼짐 확인"
        outcome.screenLocked -> "화면 잠금 확인"
        else -> "화면 잠금 미확인"
    }
    return actions.joinToString(" · ").ifBlank { "선택한 보호 동작 없음" }
}

/** 선택한 동작의 실제 결과로 완료·부분 실행·실패를 구분한다. 보류는 실패로 취급하지 않는다. */
fun protectionResultKind(outcome: ProtectionOutcome): String = when {
    outcome.deferred != null -> "보류"
    outcome.completed -> "완료"
    (outcome.homeSelected && outcome.homeAccepted) ||
        (outcome.lockSelected && (outcome.screenLocked || outcome.screenOff)) ||
        (outcome.mediaSelected && outcome.mediaWasPresent && !outcome.mediaStillPlaying && !outcome.mediaCheckFailed) -> "부분 실행"
    else -> "실패"
}
