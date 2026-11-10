package com.sukwon.batteryguardian

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.time.LocalDateTime
import java.time.ZoneId

/** 연결 상태는 프로세스에만 보관해 저장된 ON 설정과 실제 서비스 연결을 구분한다. */
object GuardianRuntime {
    val connected = MutableStateFlow(false)
    val mediaConnected = MutableStateFlow(false)
    val monitoring = MutableStateFlow(false)
    val evaluation = MutableStateFlow("아직 자동 평가 전이에요")
    val diagnostics = MutableStateFlow("접근성 연결 후 평가 입력이 표시됩니다")
    var service: ProtectionService? = null
}

/** 미디어 세션 접근용 연결점. 알림 본문을 조회·수집하는 콜백은 구현하지 않는다. */
class MediaAccessService : NotificationListenerService() {
    private val callbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { bindPlayback(it.orEmpty()) }

    /** 지원 앱의 재생 시작 신호만 관찰한다. 알림 본문 수집과 주기적 폴링은 하지 않는다. */
    private fun bindPlayback(controllers: List<MediaController>) {
        callbacks.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
        callbacks.clear()
        controllers.filter { it.packageName in ProtectionService.mediaPackages }.forEach { controller ->
            var previousState = controller.playbackState?.state
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    if (state?.state == PlaybackState.STATE_PLAYING && previousState != PlaybackState.STATE_PLAYING)
                        GuardianRuntime.service?.signalNewUse("미디어 재생 시작")
                    previousState = state?.state
                }
            }
            callbacks[controller] = callback
            controller.registerCallback(callback, Handler(Looper.getMainLooper()))
            if (previousState == PlaybackState.STATE_PLAYING) GuardianRuntime.service?.signalNewUse("새 미디어 세션")
        }
    }

    /** 연결 해제 시 관찰자도 모두 해제한다. 허용된 시스템 연결만 사용한다. */
    private fun clearPlayback() {
        callbacks.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
        callbacks.clear()
        runCatching { requireNotNull(getSystemService(MediaSessionManager::class.java)).removeOnActiveSessionsChangedListener(sessionsChanged) }
    }
    override fun onListenerConnected() {
        super.onListenerConnected()
        GuardianRuntime.mediaConnected.value = true
        val manager = requireNotNull(getSystemService(MediaSessionManager::class.java))
        val component = ComponentName(this, MediaAccessService::class.java)
        runCatching {
            manager.addOnActiveSessionsChangedListener(sessionsChanged, component, Handler(Looper.getMainLooper()))
            bindPlayback(manager.getActiveSessions(component))
        }
        GuardianRuntime.service?.requestEvaluation()
    }
    override fun onListenerDisconnected() {
        clearPlayback()
        GuardianRuntime.mediaConnected.value = false
        GuardianRuntime.service?.requestEvaluation("미디어 서비스 연결 해제")
        super.onListenerDisconnected()
    }
    override fun onDestroy() {
        clearPlayback()
        GuardianRuntime.mediaConnected.value = false
        super.onDestroy()
    }
}

/** 권한 상태를 운영체제에 조회한다. 표시 허용 권한과 알림 접근 권한은 서로 다르다. */
fun hasMediaAccess(context: Context): Boolean =
    requireNotNull(context.getSystemService(android.app.NotificationManager::class.java))
        .isNotificationListenerAccessGranted(ComponentName(context, MediaAccessService::class.java))

/** 이미 허용된 알림 접근의 시스템 연결만 다시 요청한다. 권한을 자동으로 허용하지 않는다. */
fun requestMediaReconnect(context: Context) {
    if (hasMediaAccess(context) && !GuardianRuntime.mediaConnected.value)
        NotificationListenerService.requestRebind(ComponentName(context, MediaAccessService::class.java))
}

/** 초 단위 폴링 없이 다음 시작/종료 경계만 예약한다. OS가 전달을 늦출 수 있다. */
object GuardianScheduler {
    /** 재시도도 비정확 알람으로 한 번만 예약한다. 절전 중에는 전달이 늦어질 수 있다. */
    private fun retryIntent(context: Context) = PendingIntent.getBroadcast(context, 2,
        Intent(context, ScheduleReceiver::class.java).setAction("com.sukwon.batteryguardian.RETRY"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun cancelRetry(context: Context) {
        requireNotNull(context.getSystemService(AlarmManager::class.java)).cancel(retryIntent(context))
    }
    fun scheduleRetry(context: Context, atMillis: Long) {
        requireNotNull(context.getSystemService(AlarmManager::class.java))
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, retryIntent(context))
    }

    fun schedule(context: Context, s: GuardianSettings) {
        val manager = requireNotNull(context.getSystemService(AlarmManager::class.java))
        val pending = PendingIntent.getBroadcast(context, 1,
            Intent(context, ScheduleReceiver::class.java).setAction("com.sukwon.batteryguardian.BOUNDARY"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.cancel(pending)
        if (!s.enabled || (!s.allDay && s.startMinute == s.endMinute)) { cancelRetry(context); return }
        val now = LocalDateTime.now()
        val boundaries = if (s.allDay) listOf(0) else listOf(s.startMinute, s.endMinute, 0)
        val next = boundaries.map { minute ->
            val today = now.toLocalDate().atTime(minute / 60, minute % 60)
            if (today.isAfter(now)) today else today.plusDays(1)
        }.minOrNull() ?: return
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
            next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pending)
    }
}

/** 재부팅·시간 변경·시간 경계 때 예약을 복구한다. 접근성 서비스를 강제로 켜지는 않는다. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            try {
                withTimeout(7000) {
                    val s = SettingsRepository(context).settings.first()
                    GuardianScheduler.schedule(context, s)
                    GuardianRuntime.service?.requestEvaluation(intent.action.orEmpty())
                }
            } finally { pending.finish() }
        }
    }
}
