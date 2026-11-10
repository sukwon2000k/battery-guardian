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

/** 사용자에게 보류를 알리는 150ms 진동. 시스템 진동·방해금지 정책을 우회하지 않는다. */
@Suppress("DEPRECATION")
fun vibrateDeferral(context: Context): Boolean {
    val vibrator = if (Build.VERSION.SDK_INT >= 31)
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else context.getSystemService(Vibrator::class.java)
    if (vibrator == null || !vibrator.hasVibrator()) return false
    val effect = VibrationEffect.createOneShot(150L, VibrationEffect.DEFAULT_AMPLITUDE)
    if (Build.VERSION.SDK_INT >= 33) {
        vibrator.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_NOTIFICATION).build())
    } else {
        vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build())
    }
    return true
}
