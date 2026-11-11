package com.sukwon.batteryguardian

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.*
import android.media.AudioManager
import android.media.AudioAttributes
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 배터리 이벤트로 보호를 평가한다. 성공 후에는 상세 감시를 쉬고 다음 구간의 예약만 유지한다. */
class ProtectionService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private lateinit var repository: SettingsRepository
    private var evaluationJob: Job? = null
    private var pendingEvaluation = false
    private var trigger = "연결"
    private var monitoring = false
    private var performing = false
    private var wakeRegistered = false
    private var battery = -1
    private var plugged = false
    private var foregroundPackage = ""
    private var audioCallbacksRegistered = false
    private var removeModeListener: (() -> Unit)? = null
    private var alarmAudioActive = false
    private val audioPlaybackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            val alarm = configs.orEmpty().any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }
            if (alarmAudioActive != alarm) {
                alarmAudioActive = alarm
                if (monitoring) requestEvaluation("알람 오디오 시작/종료")
            }
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { requestEvaluation(intent.action.orEmpty()) }
    }
    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT) signalNewUse("잠금 해제")
            requestEvaluation(intent.action.orEmpty())
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (wakeRegistered) return
        repository = SettingsRepository(this)
        serviceInfo = requireNotNull(serviceInfo).apply { eventTypes = 0 }
        requestMediaReconnect(this)
        GuardianRuntime.service = this
        GuardianRuntime.connected.value = true
        registerSystemReceiver(wakeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        wakeRegistered = true
        registerAudioCallbacks()
        scope.launch {
            repository.settings.collectLatest { s ->
                GuardianScheduler.schedule(this@ProtectionService, s)
                requestEvaluation("설정 변경/서비스 연결")
            }
        }
    }

    /** Android 12+는 통화 오디오 모드 변경 직후 재평가한다. 구형 OS는 기존 이벤트로 재평가한다. */
    private fun registerAudioCallbacks() {
        val audio = requireNotNull(getSystemService(AudioManager::class.java))
        runCatching {
            audio.registerAudioPlaybackCallback(audioPlaybackCallback, Handler(Looper.getMainLooper()))
            audioCallbacksRegistered = true
        }.onFailure { Log.w("BGProtection", "알람 오디오 관찰 연결 실패", it) }
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching {
                val listener = AudioManager.OnModeChangedListener {
                    if (monitoring) requestEvaluation("통화 오디오 모드 변경")
                }
                audio.addOnModeChangedListener(mainExecutor, listener)
                removeModeListener = { audio.removeOnModeChangedListener(listener) }
            }.onFailure { Log.w("BGProtection", "통화 종료 관찰 연결 실패", it) }
        }
    }

    /** 외부 앱이 임의 신호를 보내지 못하도록 동적 수신기를 비공개로 등록한다. */
    private fun registerSystemReceiver(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)
    }

    /** 성공·시간 외·OFF에는 배터리/분 이벤트와 창 이벤트를 해제한다. 연결 자체는 유지한다. */
    private fun setMonitoring(active: Boolean) {
        if (monitoring == active) return
        if (active) registerSystemReceiver(batteryReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED); addAction(Intent.ACTION_TIME_TICK)
        }) else unregisterReceiver(batteryReceiver)
        monitoring = active
        GuardianRuntime.monitoring.value = active
        serviceInfo = requireNotNull(serviceInfo).apply {
            eventTypes = if (active) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED else 0
        }
    }

    /** 마지막 시스템 배터리 스냅샷을 읽는다. 상시 폴링은 하지 않는다. */
    private fun readBattery() {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
        plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    /** 정확한 차단 이유와 평가 입력을 UI/Logcat에 남긴다. 알림 본문·화면 내용은 기록하지 않는다. */
    private fun report(message: String, s: GuardianSettings) {
        GuardianRuntime.evaluation.value = message
        GuardianRuntime.diagnostics.value = "${LocalDateTime.now()} ${ZoneId.systemDefault()} · 잔량 $battery% · 충전 $plugged · 시간 ${s.startMinute}/${s.endMinute}분 · 기준 ${s.threshold}% · 24시간 ${s.allDay} · 반복 ${s.repeatAllowed}/${s.repeatArmed} · 선택 ${s.pauseMedia}/${s.goHome}/${s.lockScreen} · 이벤트 $trigger"
        Log.i("BGProtection", "$message | ${GuardianRuntime.diagnostics.value}")
    }

    /** 이벤트 폭주 때 작업을 쌓지 않고 최신 상태로 한 번 더 평가한다. 쓰기는 mutex로 직렬화한다. */
    fun requestEvaluation(source: String = "시스템 연결/예약") {
        if (!::repository.isInitialized || !GuardianRuntime.connected.value) return
        trigger = source
        pendingEvaluation = true
        if (evaluationJob?.isActive == true) return
        evaluationJob = scope.launch {
            do {
                pendingEvaluation = false
                try {
                    mutex.withLock { evaluateAutomatic() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    GuardianRuntime.evaluation.value = "평가 오류 · ${e.javaClass.simpleName} · Logcat 확인 필요"
                    Log.e("BGProtection", "evaluation failed", e)
                }
            } while (pendingEvaluation)
        }
    }

    /** 최신 저장값·기기 시각·권한으로 판단하고, 시도와 완료 이력을 따로 저장한다. */
    private suspend fun evaluateAutomatic() {
        var s = repository.settings.first()
        val now = LocalDateTime.now()
        val window = ProtectionEvaluator.windowAt(s, now)
        val exhausted = s.attemptWindow == window && s.attemptCount >= ProtectionPolicy.MAX_ATTEMPTS
        val active = s.enabled && window != null && (s.repeatAllowed || s.lastWindow != now.toLocalDate().toString()) && !exhausted
        setMonitoring(active)
        readBattery()
        // 잔량이 회복되거나 충전기를 연결한 뒤 다시 내려가는 경우도 새 반복 회차로 본다.
        if (s.repeatAllowed && !s.repeatArmed && (battery > s.threshold || plugged)) {
            repository.armRepeat()
            s = repository.settings.first()
        }
        val decision = ProtectionEvaluator.evaluate(s, now, battery, plugged)
        if (!decision.shouldProtect) {
            if (s.lastDeferredKey.isNotEmpty()) repository.clearDeferral()
            GuardianScheduler.cancelRetry(this)
            report(decision.message, s)
            return
        }
        val blocked = when {
            s.pauseMedia && !hasMediaAccess(this) -> ProtectionDeferral("MEDIA_PERMISSION", "알림 접근 권한이 없어 보호를 기다리고 있어요")
            s.pauseMedia && !GuardianRuntime.mediaConnected.value -> ProtectionDeferral("MEDIA_CONNECTION", "미디어 서비스 연결을 기다리고 있어요")
            else -> interruption()
        }
        if (blocked != null) {
            deferAutomatic(blocked, s)
            return
        }
        if (s.lastDeferredKey.isNotEmpty()) repository.clearDeferral()
        // 일시정지만 선택했는데 재생 대상이 없으면 실패 횟수를 소모하지 않고 재생 시작을 기다린다.
        if (s.pauseMedia && !s.goHome && !s.lockScreen) {
            val targets = try { playingSessions() } catch (_: RuntimeException) {
                report("미디어 세션 접근 실패 · 알림 접근 연결을 확인해주세요", s)
                return
            }
            if (targets.isEmpty()) {
                GuardianScheduler.cancelRetry(this)
                report("일시정지할 지원 미디어 재생을 기다려요", s)
                return
            }
        }
        val retry = ProtectionPolicy.retry(s, decision.window, System.currentTimeMillis())
        if (!retry.allowed) {
            if (retry.nextAtMillis != null) GuardianScheduler.scheduleRetry(this, retry.nextAtMillis)
            else GuardianScheduler.cancelRetry(this)
            report(retry.message, s)
            return
        }
        val startedAtMillis = System.currentTimeMillis()
        repository.beginAttempt(decision.window, startedAtMillis)
        report("자동 보호 실행 중 · 미디어/홈/잠금 결과 확인", s)
        val outcome = try {
            performProtection(s)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("BGProtection", "protection failed", e)
            ProtectionOutcome(false, false, true, true, "보호 예외: ${e.javaClass.simpleName}",
                mediaSelected = s.pauseMedia, homeSelected = s.goHome, lockSelected = s.lockScreen)
        }
        val deferred = outcome.deferred
        if (deferred != null) {
            repository.undoAttempt(s, startedAtMillis)
            deferAutomatic(deferred, s)
            return
        }
        val result = "[자동 ${protectionResultKind(outcome)}] ${outcome.description}"
        if (outcome.completed) repository.complete(result, now.toLocalDate().toString(), System.currentTimeMillis(), protectionSummary(outcome))
        else repository.record(result, summary = protectionSummary(outcome))
        s = repository.settings.first()
        if (outcome.completed) {
            setMonitoring(s.repeatAllowed)
            GuardianScheduler.cancelRetry(this)
            report(if (s.repeatAllowed) "보호 완료 · 다음 앱 사용/미디어 재생을 기다려요" else "오늘 보호 완료 · 내일까지 상세 감시를 쉬어요", s)
        } else {
            val next = ProtectionPolicy.retry(s, decision.window, System.currentTimeMillis())
            if (next.nextAtMillis != null) GuardianScheduler.scheduleRetry(this, next.nextAtMillis)
            report(if (next.allowed) "다음 이벤트에서 재평가해요" else next.message, s)
        }
    }

    /** 보류를 별도 기록하고, 동일 상황에서는 진동을 되풀이하지 않는다. 실패/완료 이력은 건드리지 않는다. */
    private suspend fun deferAutomatic(reason: ProtectionDeferral, s: GuardianSettings) {
        GuardianScheduler.cancelRetry(this)
        val notify = repository.recordDeferral(reason, System.currentTimeMillis())
        report(reason.message, s)
        if (notify) {
            val requested = runCatching { vibrateDeferral(this) }
                .onFailure { Log.w("BGProtection", "보류 진동 요청 실패", it) }.getOrDefault(false)
            Log.i("BGProtection", "보류 알림: ${reason.key} / 진동 요청 $requested (실제 진동은 시스템 정책에 따름)")
        }
    }

    /** 알람 용도의 활성 오디오와 통화 모드를 확인한다. 타사 앱이 용도를 잘못 지정하면 놓칠 수 있다. */
    private fun interruption(): ProtectionDeferral? {
        val audio = requireNotNull(getSystemService(AudioManager::class.java))
        val mode = audio.mode
        if (mode == AudioManager.MODE_RINGTONE)
            return ProtectionDeferral("CALL", "전화가 울리고 있어 보호를 기다리고 있어요")
        if (mode != AudioManager.MODE_NORMAL)
            return ProtectionDeferral("CALL", "통화 중이라 보호를 기다리고 있어요")
        val alarm = runCatching {
            audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }
        }.getOrDefault(alarmAudioActive)
        if (alarm) return ProtectionDeferral("ALARM", "알람이 울리고 있어 보호를 기다리고 있어요")
        if (foregroundPackage in clockPackages)
            return ProtectionDeferral("CLOCK_SCREEN", "시계·알람 화면을 사용 중이라 보호를 기다리고 있어요")
        return null
    }
    private fun interruptionReason(): String? = interruption()?.message

    /** 명시적으로 확인한 수동 테스트. 자동 이력/시도 횟수를 소모하지 않는다. */
    suspend fun runManualTest(): String = scope.async {
        mutex.withLock {
            val selected = repository.settings.first()
            val reason = when {
                selected.pauseMedia && (!hasMediaAccess(this@ProtectionService) || !GuardianRuntime.mediaConnected.value) -> "미디어 접근 권한/연결 필요"
                else -> interruptionReason()
            }
            var summary: String? = null
            val result = if (reason != null) "[수동 보류] $reason" else try {
                val outcome = performProtection(selected)
                summary = protectionSummary(outcome)
                if (outcome.deferred != null) "[수동 보류] ${outcome.description}"
                else "[수동 ${protectionResultKind(outcome)}] ${outcome.description}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "[수동 오류] ${e.javaClass.simpleName}"
            }
            repository.record(result, summary = summary)
            result
        }
    }.await()

    /** 이력을 지우면서 보호를 OFF로 바꾼다. 실제 실행 중이면 작업이 끝난 뒤 처리한다. */
    suspend fun resetForRetest() = mutex.withLock {
        repository.resetForRetest()
        GuardianScheduler.cancelRetry(this)
        requestEvaluation("사용자 재시험 준비")
    }

    /** 활성 상태인 지원 미디어만 반환한다. 범용 재생/정지 토글은 사용하지 않는다. */
    private fun playingSessions(): List<MediaController> =
        requireNotNull(getSystemService(MediaSessionManager::class.java))
            .getActiveSessions(ComponentName(this, MediaAccessService::class.java)).filter {
                it.packageName in mediaPackages && it.playbackState?.state in setOf(
                    PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING)
            }

    /** 선택된 동작만 순서대로 실행한다. 선택하지 않은 동작은 성공 여부나 권한 검사에 포함하지 않는다. */
    private suspend fun performProtection(selected: GuardianSettings): ProtectionOutcome {
        performing = true
        try {
            fun deferredOutcome(reason: ProtectionDeferral) = ProtectionOutcome(false, false, false, false,
                reason.message, selected.pauseMedia, selected.goHome, selected.lockScreen, deferred = reason)
            // 조건 검사와 실제 동작 사이에 통화가 시작됐을 수 있어 실행 직전에도 확인한다.
            interruption()?.let { return deferredOutcome(it) }
            var requests = 0
            var present = false
            var mediaError = false
            if (selected.pauseMedia) {
                try {
                    val targets = playingSessions()
                    present = targets.isNotEmpty()
                    targets.forEach { controller ->
                        try { controller.transportControls.pause(); requests++ }
                        catch (_: RuntimeException) { mediaError = true }
                    }
                } catch (_: RuntimeException) { mediaError = true }
            }
            interruption()?.let { return deferredOutcome(it) }
            val keyguard = requireNotNull(getSystemService(KeyguardManager::class.java))
            val power = requireNotNull(getSystemService(PowerManager::class.java))
            val displays = requireNotNull(getSystemService(DisplayManager::class.java))
            // 실제 기본 디스플레이 전원을 확인한다. 비대화형 여부만으로 AOD 화면을 꺼짐으로 단정하지 않는다.
            fun screenIsOff(): Boolean {
                val state = displays.getDisplay(Display.DEFAULT_DISPLAY)?.state ?: Display.STATE_UNKNOWN
                return state == Display.STATE_OFF || (state == Display.STATE_UNKNOWN && !power.isInteractive)
            }
            val home = if (selected.goHome) keyguard.isKeyguardLocked || performGlobalAction(GLOBAL_ACTION_HOME) else false
            if (selected.goHome) delay(350)
            val interruptedReason = interruption()
            if (interruptedReason != null) return deferredOutcome(interruptedReason)
            val lockAccepted = selected.lockScreen &&
                (screenIsOff() || keyguard.isKeyguardLocked || performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN))
            // 화면 전원 전환은 비동기다. 기존 700ms 후 확인하되, 필요하면 최대 1초만 더 기다린다.
            // 작업 한 번에 한정된 확인이며 상시 폴링/화면 켜기는 하지 않는다.
            delay(700)
            if (selected.lockScreen) {
                for (check in 1..4) {
                    if (screenIsOff() || keyguard.isKeyguardLocked) break
                    delay(250)
                }
            }
            val locked = keyguard.isKeyguardLocked
            val screenOff = screenIsOff()
            val displayState = displays.getDisplay(Display.DEFAULT_DISPLAY)?.state ?: Display.STATE_UNKNOWN
            var stillPlaying = false
            if (selected.pauseMedia) {
                try { stillPlaying = playingSessions().isNotEmpty() }
                catch (_: RuntimeException) { mediaError = true }
            }
            // 화면 전환을 기다리는 동안 시작된 통화/알람도 실패 횟수로 계산하지 않는다.
            interruption()?.let { return deferredOutcome(it) }
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM/dd HH:mm:ss"))
            val mediaText = if (selected.pauseMedia) "pause $requests 건 요청 / 지원 재생 지속 $stillPlaying / 오류 $mediaError" else "미디어 건너뜀"
            val homeText = if (selected.goHome) "홈 요청 수락/이미 잠김 $home" else "홈 이동 건너뜀"
            val lockText = if (selected.lockScreen) "잠금 요청/이미 꺼짐 $lockAccepted / 실제 잠김 $locked / 화면 꺼짐 $screenOff / 화면 상태 $displayState / 대화형 ${power.isInteractive}" else "잠금 건너뜀"
            return ProtectionOutcome(home, locked, stillPlaying, mediaError,
                "$stamp · $mediaText / $homeText / $lockText", selected.pauseMedia, selected.goHome, selected.lockScreen, present, screenOff)
        } finally { performing = false }
    }

    /** 반복 모드에서 새 사용을 감지한다. 보호 실행 중 발생한 자체 창 전환은 무시한다. */
    fun signalNewUse(source: String) {
        if (performing || !::repository.isInitialized) return
        scope.launch {
            mutex.withLock { repository.armRepeat() }
            requestEvaluation(source)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (monitoring && event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val nextPackage = event.packageName?.toString().orEmpty()
            val changed = foregroundPackage != nextPackage
            foregroundPackage = nextPackage
            val homePackage = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo?.packageName
            if (changed && nextPackage.isNotBlank() && nextPackage != packageName &&
                nextPackage != homePackage && nextPackage != "com.android.systemui" && nextPackage !in clockPackages)
                signalNewUse("다른 앱 사용")
            requestEvaluation("앱 화면 변경")
        }
    }
    override fun onInterrupt() { GuardianRuntime.evaluation.value = "접근성 서비스 중단 신호 · 연결 상태 확인 필요" }
    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }
    /** 시스템 연결 해제 시 수신기·평가 작업을 해제한다. 연결을 강제로 다시 켜지 않는다. */
    private fun cleanup() {
        if (monitoring) unregisterReceiver(batteryReceiver)
        if (wakeRegistered) unregisterReceiver(wakeReceiver)
        if (audioCallbacksRegistered) {
            runCatching { requireNotNull(getSystemService(AudioManager::class.java)).unregisterAudioPlaybackCallback(audioPlaybackCallback) }
            audioCallbacksRegistered = false
        }
        runCatching { removeModeListener?.invoke() }
        removeModeListener = null
        monitoring = false; wakeRegistered = false
        GuardianRuntime.monitoring.value = false
        GuardianRuntime.connected.value = false
        GuardianRuntime.service = null
        scope.coroutineContext.cancelChildren()
    }
    override fun onDestroy() { cleanup(); scope.cancel(); super.onDestroy() }

    companion object {
        val mediaPackages = setOf("com.google.android.youtube", "com.google.android.apps.youtube.music",
            "com.spotify.music", "com.sec.android.app.music", "org.videolan.vlc")
        val clockPackages = setOf("com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock")
    }
}
