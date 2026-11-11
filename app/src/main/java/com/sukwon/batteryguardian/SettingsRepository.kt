package com.sukwon.batteryguardian

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

// Context 확장으로 저장소를 한 번만 생성한다. UI와 서비스가 같은 파일을 사용한다.
private val Context.guardianDataStore by preferencesDataStore("guardian")

/** 설정을 기기 안에 저장하며 Flow로 변경을 전달한다. 알림 본문은 저장하지 않는다. */
class SettingsRepository(context: Context) {
    private val store = context.applicationContext.guardianDataStore
    private object Keys {
        val history = stringPreferencesKey("protection_history_v1")
        val enabled = booleanPreferencesKey("enabled")
        val start = intPreferencesKey("start")
        val end = intPreferencesKey("end")
        val threshold = intPreferencesKey("threshold")
        val window = stringPreferencesKey("window")
        val result = stringPreferencesKey("result")
        val attemptWindow = stringPreferencesKey("attempt_window")
        val attempts = intPreferencesKey("attempt_count")
        val attemptTime = longPreferencesKey("attempt_time")
        val allDay = booleanPreferencesKey("all_day")
        val repeatAllowed = booleanPreferencesKey("repeat_allowed")
        val pauseMedia = booleanPreferencesKey("pause_media")
        val goHome = booleanPreferencesKey("go_home")
        val lockScreen = booleanPreferencesKey("lock_screen")
        val repeatArmed = booleanPreferencesKey("repeat_armed")
        val successTime = longPreferencesKey("success_time")
        val deferredKey = stringPreferencesKey("deferred_key")
        val vibrationTime = longPreferencesKey("vibration_time")
    }
    val settings = store.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { p ->
        GuardianSettings(
            p[Keys.enabled] ?: false, (p[Keys.start] ?: 0).coerceIn(0, 1439),
            (p[Keys.end] ?: 420).coerceIn(0, 1439), (p[Keys.threshold] ?: 20).coerceIn(1, 100),
            p[Keys.window] ?: "", p[Keys.result] ?: "아직 실행 기록이 없어요",
            p[Keys.attemptWindow] ?: "", p[Keys.attempts] ?: 0, p[Keys.attemptTime] ?: 0L,
            p[Keys.allDay] ?: false, p[Keys.repeatAllowed] ?: false,
            p[Keys.pauseMedia] ?: true, p[Keys.goHome] ?: true, p[Keys.lockScreen] ?: true,
            p[Keys.repeatArmed] ?: true, p[Keys.successTime] ?: 0L,
            p[Keys.deferredKey] ?: "", p[Keys.vibrationTime] ?: 0L
        )
    }
    /** 최근 30개를 최신순으로 제공한다. 과거 버전의 마지막 결과는 UI 상세에서 확인할 수 있다. */
    val history = store.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { readHistory(it[Keys.history]) }

    /** 잘못된 개별 항목은 건너뛴다. 기록 손상이 설정이나 자동 보호를 중단시키지 않게 한다. */
    private fun readHistory(raw: String?): List<ProtectionHistoryEntry> {
        val array = runCatching { JSONArray(raw ?: "[]") }.getOrElse { return emptyList() }
        return (0 until minOf(array.length(), 30)).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ProtectionHistoryEntry(item.optLong("at"), item.optString("kind"),
                item.optString("summary"), item.optString("detail"))
        }
    }

    /** 설정 변경과 같은 DataStore 트랜잭션 안에서 기록을 추가하고 오래된 항목을 버린다. */
    private fun appendHistory(p: MutablePreferences, kind: String, summary: String, detail: String,
                              atMillis: Long = System.currentTimeMillis()) {
        val entries = listOf(ProtectionHistoryEntry(atMillis, kind, summary.take(300), detail.take(2000))) +
            readHistory(p[Keys.history])
        val array = JSONArray()
        entries.take(30).forEach { entry ->
            array.put(JSONObject().put("at", entry.atMillis).put("kind", entry.kind)
                .put("summary", entry.summary).put("detail", entry.detail))
        }
        p[Keys.history] = array.toString()
    }

    /** 표시용 기록만 삭제한다. 하루 한 번 완료 판정과 실패 시도 제한을 초기화하지 않는다. */
    suspend fun clearHistory() { store.edit { p ->
        p.remove(Keys.history)
        p[Keys.result] = "아직 실행 기록이 없어요"
    } }

    /** 시간 범위와 24시간 여부를 한 번에 저장해 중간 상태로 실행되는 것을 피한다. */
    suspend fun setSchedule(allDay: Boolean, start: Int, end: Int) {
        require(start in 0..1439 && end in 0..1439 && (allDay || start != end))
        store.edit { it[Keys.allDay] = allDay; it[Keys.start] = start; it[Keys.end] = end }
    }
    suspend fun setAllDay(value: Boolean) { store.edit { it[Keys.allDay] = value } }
    /** 횟수 설정은 성공 기록을 지우지 않는다. 반복을 선택하면 다음 사용을 보호할 준비만 한다. */
    suspend fun setRepeatAllowed(value: Boolean) {
        store.edit { it[Keys.repeatAllowed] = value; it[Keys.repeatArmed] = true }
    }
    /** 빠른 연속 체크에도 다른 선택을 덮어쓰지 않도록 최신 저장값에서 한 항목만 변경한다. */
    suspend fun setAction(action: ProtectionAction, value: Boolean) {
        store.edit { p ->
            val media = if (action == ProtectionAction.MEDIA) value else p[Keys.pauseMedia] ?: true
            val home = if (action == ProtectionAction.HOME) value else p[Keys.goHome] ?: true
            val lock = if (action == ProtectionAction.LOCK) value else p[Keys.lockScreen] ?: true
            if (media || home || lock) {
                p[Keys.pauseMedia] = media; p[Keys.goHome] = home; p[Keys.lockScreen] = lock
            }
        }
    }
    /** 적어도 한 동작을 남긴다. 모두 해제하려면 메인 자동 보호를 OFF로 한다. */
    suspend fun setActions(media: Boolean, home: Boolean, lock: Boolean) {
        require(media || home || lock)
        store.edit { it[Keys.pauseMedia] = media; it[Keys.goHome] = home; it[Keys.lockScreen] = lock }
    }
    /** 반복 모드의 새 사용 신호만 준비 상태로 바꾼다. 실패 3회 제한은 이 신호로 초기화하지 않는다. */
    suspend fun armRepeat() {
        store.edit { if (it[Keys.repeatAllowed] == true && it[Keys.repeatArmed] == false) it[Keys.repeatArmed] = true }
    }
    /** 선택한 동작이 완료된 뒤에만 기록한다. 다음 반복 회차의 실패 제한은 여기서 새로 시작한다. */
    suspend fun complete(result: String, day: String, nowMillis: Long, summary: String = "선택한 보호 동작 완료") {
        store.edit { p ->
            appendHistory(p, "자동 완료", summary, result, nowMillis)
            p[Keys.result] = result; p[Keys.window] = day; p[Keys.successTime] = nowMillis
            p[Keys.repeatArmed] = false
            p.remove(Keys.attemptWindow); p.remove(Keys.attempts); p.remove(Keys.attemptTime)
        }
    }
    suspend fun setEnabled(value: Boolean) { store.edit { it[Keys.enabled] = value } }
    suspend fun setThreshold(value: Int) { store.edit { it[Keys.threshold] = value.coerceIn(1, 100) } }
    suspend fun setTime(start: Int, end: Int) {
        require(start in 0..1439 && end in 0..1439 && start != end)
        store.edit { it[Keys.start] = start; it[Keys.end] = end }
    }
    /** 보류는 실패/완료와 분리해서 기록한다. 반환값은 진동을 새로 요청할지 여부다. */
    suspend fun recordDeferral(reason: ProtectionDeferral, nowMillis: Long): Boolean {
        var notify = false
        store.edit { p ->
            notify = DeferralFeedbackPolicy.shouldVibrate(p[Keys.deferredKey] ?: "", reason.key,
                p[Keys.vibrationTime] ?: 0L, nowMillis)
            // 같은 보류가 계속되는 동안은 한 건만 남겨 기록과 저장 작업을 줄인다.
            if (p[Keys.deferredKey] != reason.key)
                appendHistory(p, "자동 보류", reason.message, "[자동 보류] ${reason.message}", nowMillis)
            p[Keys.deferredKey] = reason.key
            p[Keys.result] = "[자동 보류] ${reason.message}"
            if (notify) p[Keys.vibrationTime] = nowMillis
        }
        return notify
    }
    /** 보류가 해소되면 다음 보류 상황을 구분한다. 진동 간격 기록은 그대로 둔다. */
    suspend fun clearDeferral() { store.edit { it.remove(Keys.deferredKey) } }

    /** 실행 직후 통화/알람이 시작된 경우, 이번 시도만 되돌려 실패 횟수에 넣지 않는다. */
    suspend fun undoAttempt(previous: GuardianSettings, startedAtMillis: Long) {
        store.edit { p ->
            if (p[Keys.attemptTime] == startedAtMillis) {
                p[Keys.attemptWindow] = previous.attemptWindow
                p[Keys.attempts] = previous.attemptCount
                p[Keys.attemptTime] = previous.lastAttemptMillis
            }
        }
    }

    /** 동작 직전 시도만 기록한다. 성공 이력과 분리해 예외 발생 후에도 재시도할 수 있다. */
    suspend fun beginAttempt(window: String, nowMillis: Long) {
        store.edit { p ->
            val oldCount = if (p[Keys.attemptWindow] == window) p[Keys.attempts] ?: 0 else 0
            p[Keys.attemptWindow] = window
            p[Keys.attempts] = oldCount + 1
            p[Keys.attemptTime] = nowMillis
            p[Keys.result] = "[자동] 보호 시도 ${oldCount + 1}회 · 결과 확인 중"
        }
    }

    /** 안전한 재시험: 자동 보호를 끄고 이력만 지운다. 시간·잔량·권한은 보존한다. */
    suspend fun resetForRetest() {
        store.edit { p ->
            p[Keys.enabled] = false
            p.remove(Keys.window); p.remove(Keys.attemptWindow)
            p.remove(Keys.attempts); p.remove(Keys.attemptTime)
            p.remove(Keys.successTime); p[Keys.repeatArmed] = true
            p.remove(Keys.deferredKey)
            p[Keys.result] = "재시험 준비 완료 · 조건 확인 후 자동 보호를 직접 켜주세요"
        }
    }

    /** window 비어 있으면 수동 테스트 기록만 남기고 자동 실행 이력은 바꾸지 않는다. */
    suspend fun record(result: String, window: String = "", summary: String? = null) {
        store.edit { p ->
            val kind = result.substringAfter("[", "기록").substringBefore("]").take(30)
            val readable = summary ?: when {
                "보류" in kind -> result.substringAfter("]", result).trim()
                "오류" in kind -> "보호 중 오류 발생 · 상세 확인 필요"
                else -> "보호 실행 결과 · 상세 확인 필요"
            }
            appendHistory(p, kind, readable, result)
            p[Keys.result] = result
            if (window.isNotBlank()) p[Keys.window] = window
        }
    }
}
