package com.sukwon.batteryguardian

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** 실패와 구분해 표시할 보류 원인. key는 중복 진동 방지용이며 개인정보를 포함하지 않는다. */
data class ProtectionDeferral(val key: String, val message: String)

/** 동일 보류가 이어지는 동안 한 번만, 다른 보류여도 최소 5분 간격으로 짧은 진동을 허용한다. */
object DeferralFeedbackPolicy {
    const val MIN_INTERVAL_MILLIS = 5 * 60_000L
    fun shouldVibrate(activeKey: String, nextKey: String, lastVibrationMillis: Long, nowMillis: Long): Boolean {
        if (nextKey.isBlank() || activeKey == nextKey) return false
        return lastVibrationMillis == 0L ||
            (nowMillis >= lastVibrationMillis && nowMillis - lastVibrationMillis >= MIN_INTERVAL_MILLIS)
    }
}

/**
 * context의 진동 장치에 보류용 150ms 또는 test=true인 수동 시험용 350ms 진동을 요청한다.
 * 반환값 true는 요청했다는 뜻이며 실제 진동 확인은 아니다. 무음·방해금지 정책은 우회하지 않는다.
 */
@Suppress("DEPRECATION")
fun vibrateDeferral(context: Context, test: Boolean = false): Boolean {
    val vibrator = if (Build.VERSION.SDK_INT >= 31)
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else context.getSystemService(Vibrator::class.java)
    if (vibrator == null || !vibrator.hasVibrator()) return false
    val effect = VibrationEffect.createOneShot(if (test) 350L else 150L, VibrationEffect.DEFAULT_AMPLITUDE)
    if (Build.VERSION.SDK_INT >= 33) {
        vibrator.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_NOTIFICATION).build())
    } else {
        vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build())
    }
    return true
}

/**
 * 진동 테스트의 확인 가능한 상태와 확인 불가능한 부분을 구분해서 반환한다.
 * 휴대폰의 진동 강도 및 실제 모터 동작 여부를 추측하지 않으며 시스템 설정을 바꾸지 않는다.
 */
@Suppress("DEPRECATION")
fun vibrationDiagnostics(context: Context): String {
    val vibrator = if (Build.VERSION.SDK_INT >= 31)
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else context.getSystemService(Vibrator::class.java)
    val audio = context.getSystemService(android.media.AudioManager::class.java)
    val notification = context.getSystemService(android.app.NotificationManager::class.java)
    val mode = when (audio?.ringerMode) {
        android.media.AudioManager.RINGER_MODE_SILENT -> "무음"
        android.media.AudioManager.RINGER_MODE_VIBRATE -> "진동"
        android.media.AudioManager.RINGER_MODE_NORMAL -> "소리"
        else -> "확인 불가"
    }
    val dnd = runCatching { notification?.currentInterruptionFilter }.getOrNull()
    val filter = when (dnd) {
        android.app.NotificationManager.INTERRUPTION_FILTER_ALL -> "제한 없음"
        android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "우선순위만 허용"
        android.app.NotificationManager.INTERRUPTION_FILTER_NONE -> "차단"
        android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS -> "알람만 허용"
        else -> "확인 불가"
    }
    return "진동 장치: ${if (vibrator?.hasVibrator() == true) "있음" else "없음"}\n" +
        "소리 모드: $mode\n방해금지 필터: $filter\n\n" +
        "무음 모드에서는 보류 알림 진동이 차단될 수 있어요. 알림 진동을 받으려면 진동 모드를 사용해주세요. " +
        "삼성 휴대폰: 설정 → 소리 및 진동 → 진동 세기에서 알림 진동 강도를 확인해주세요. " +
        "방해금지 설정도 확인해주세요. 메뉴 이름은 기기마다 달라요.\n\n" +
        "에뮬레이터는 실제 진동을 느낄 수 없어요. 진동 요청 성공과 실제 진동은 달라요. " +
        "앱에서는 실제 진동 여부나 모든 제조사의 강도 설정을 확인할 수 없어요."
}
