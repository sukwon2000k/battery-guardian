package com.sukwon.batteryguardian

import android.content.*
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 단일 화면의 시작점. 실제 자동 감시는 접근성 서비스에 맡긴다. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = SettingsRepository(this)
        setContent { GuardianHome(this, repository) }
    }
}

/** 자정부터의 분 단위 시각을 읽기 쉬운 24시간제로 표시한다. */
private fun timeLabel(minute: Int): String {
    val hour = minute / 60
    return String.format(Locale.KOREA, "%s %d:%02d", if (hour < 12) "오전" else "오후", if (hour % 12 == 0) 12 else hour % 12, minute % 60)
}

/** 설정·권한·시험 도구를 제공한다. 조작한 설정만 저장해 서비스 상태를 덮어쓰지 않는다. */
@Composable
private fun GuardianHome(activity: ComponentActivity, repository: SettingsRepository) {
    val saved by produceState<GuardianSettings?>(initialValue = null, repository) {
        repository.settings.collect { value = it }
    }
    val s = saved ?: return
    val history by repository.history.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val connected by GuardianRuntime.connected.collectAsState()
    val mediaConnected by GuardianRuntime.mediaConnected.collectAsState()
    val evaluation by GuardianRuntime.evaluation.collectAsState()
    val diagnostics by GuardianRuntime.diagnostics.collectAsState()
    val monitoring by GuardianRuntime.monitoring.collectAsState()
    var accessibilityGranted by remember { mutableStateOf(hasAccessibilityAccess(activity)) }
    var mediaGranted by remember { mutableStateOf(hasMediaAccess(activity)) }
    var battery by remember { mutableIntStateOf(-1) }
    var plugged by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var showTime by remember { mutableStateOf(false) }
    var showPermissions by remember { mutableStateOf(false) }
    var permissionDetail by remember { mutableStateOf("") }
    var reportText by remember { mutableStateOf("") }
    var vibrationReport by remember { mutableStateOf("") }
    var showTests by remember { mutableStateOf(false) }
    var confirmTest by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var transientMessage by remember { mutableStateOf("") }
    // 앱 복귀마다 권한을 재검사한다. 안내를 닫는 것만으로는 다시 띄우지 않는다.
    var resumeCount by remember { mutableIntStateOf(0) }

    DisposableEffect(activity) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                    battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
                    plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                }
                now = LocalDateTime.now()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED); addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else activity.registerReceiver(receiver, filter)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityGranted = hasAccessibilityAccess(activity)
                mediaGranted = hasMediaAccess(activity)
                requestMediaReconnect(activity)
                now = LocalDateTime.now()
                resumeCount++
            }
            // 다른 화면으로 이동하면 수동 테스트의 예약을 취소한다.
            if (event == Lifecycle.Event.ON_STOP) countdown = 0
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.unregisterReceiver(receiver); activity.lifecycle.removeObserver(observer) }
    }
    // 앱 실행·설정 복귀 시 부족한 권한을 안내한다. 이미 허용된 서비스의 연결 지연은
    // 새 권한 요청으로 취급하지 않는다. 미디어 미선택 시 알림 접근을 요구하지 않는다.
    LaunchedEffect(resumeCount, s.pauseMedia, accessibilityGranted, mediaGranted) {
        val missingPermission = !accessibilityGranted || (s.pauseMedia && !mediaGranted)
        if (missingPermission && permissionDetail.isBlank()) showPermissions = true
        else if (!missingPermission) showPermissions = false
    }
    LaunchedEffect(Unit) { requestMediaReconnect(activity) }
    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            if (countdown == 1) {
                countdown = 0
                // 카운트가 0으로 바뀌어도 보호 동작 코루틴이 취소되지 않도록 별도로 실행한다.
                scope.launch {
                    val result = GuardianRuntime.service?.runManualTest()
                    transientMessage = if (result == null) "접근성 서비스가 연결되지 않았어요"
                        else "수동 테스트 결과를 최근 보호 기록에서 확인해주세요"
                }
            } else countdown--
        }
    }
    val ready = accessibilityGranted && connected && (!s.pauseMedia || (mediaGranted && mediaConnected))
    val decision = ProtectionEvaluator.evaluate(s, now, battery, plugged)
    val status = when {
        !s.enabled -> decision.message
        !accessibilityGranted -> "접근성을 연결해주세요"
        !connected -> "접근성 허용됨 · 서비스 연결 대기"
        s.pauseMedia && !mediaGranted -> "미디어 접근을 연결해주세요"
        s.pauseMedia && !mediaConnected -> "미디어 접근 허용됨 · 서비스 연결 대기"
        else -> evaluation
    }
    val background = if (s.enabled) Color(0xFF232B35) else Color(0xFFF7F3EA)
    val foreground = if (s.enabled) Color(0xFFF5F0E5) else Color(0xFF343A34)
    val accent = if (s.enabled) Color(0xFFA8BFA6) else Color(0xFF70866F)
    val panel = if (s.enabled) Color(0xFF303A46) else Color(0xFFEDE8DD)
    val colors = if (s.enabled) darkColorScheme(primary = accent, background = background,
        surface = background, onSurface = foreground, onBackground = foreground,
        onPrimary = Color(0xFF232B35), surfaceVariant = panel)
        else lightColorScheme(primary = accent, background = background, surface = background,
            onSurface = foreground, onBackground = foreground, onPrimary = Color.White, surfaceVariant = panel)
    MaterialTheme(colorScheme = colors) {
        Surface(modifier = Modifier.fillMaxSize(), color = background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 26.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("배터리 지킴이", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                if (s.enabled) GuardianNightMeadow()
                else Image(painterResource(R.drawable.sheep_resting),
                    "앉아서 쉬는 양", Modifier.size(218.dp))
                Text(if (s.enabled) "오늘 밤도 내가 지켜줄게" else "지금은 쉬고 있어요",
                    fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(if (s.pauseMedia) "미디어 일시정지" else null,
                    if (s.goHome) "홈 이동" else null, if (s.lockScreen) "화면 잠금" else null).joinToString(" · "), fontSize = 13.sp,
                    modifier = Modifier.padding(top = 10.dp, bottom = 24.dp))
                Row(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(24.dp)).padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("자동 보호", fontSize = 20.sp, fontWeight = FontWeight.Medium)
                        Text(if (s.enabled) "켜짐" else "꺼짐", fontSize = 14.sp)
                    }
                    Switch(s.enabled, onCheckedChange = { enabled ->
                        scope.launch { repository.setEnabled(enabled) }
                        if (enabled && !ready) showPermissions = true
                    })
                }
                // 긴 권한 토글 영역 대신 자동 보호 바로 아래에 상태와 진입점을 한 줄로 둔다.
                TextButton(onClick = { showPermissions = true }) {
                    Text(when {
                        !accessibilityGranted || (s.pauseMedia && !mediaGranted) -> "권한 연결 필요 · 연결하기"
                        !ready -> "권한 허용됨 · 서비스 연결 확인"
                        else -> "보호 권한 연결됨 · 관리"
                    }, fontSize = 13.sp)
                }
                Text("${if (s.allDay) "24시간" else "${timeLabel(s.startMinute)}~${timeLabel(s.endMinute)}"} · ${s.threshold}% 이하 · ${if (s.repeatAllowed) "필요할 때마다" else "하루 한 번"}",
                    fontSize = 13.sp, color = accent)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("몇 시부터 지켜줄까?", fontSize = 16.sp)
                        Text(if (s.allDay) "24시간 항상 보호" else "${timeLabel(s.startMinute)} — ${timeLabel(s.endMinute)}",
                            fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { showTime = true }) { Text("변경") }
                }
                Spacer(Modifier.height(24.dp))
                Text("배터리가 얼마나 남으면 쉴까?", Modifier.fillMaxWidth(), fontSize = 16.sp)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 15, 20, 25).forEach { value ->
                        FilterChip(s.threshold == value, { scope.launch { repository.setThreshold(value) } },
                            label = { Text("$value%", fontSize = 16.sp) }, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("얼마나 자주 지켜줄까?", Modifier.fillMaxWidth(), fontSize = 16.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!s.repeatAllowed, { scope.launch { repository.setRepeatAllowed(false) } }, label = { Text("하루 한 번") })
                    FilterChip(s.repeatAllowed, { scope.launch { repository.setRepeatAllowed(true) } }, label = { Text("필요할 때마다") })
                }
                Text(if (s.repeatAllowed) "다시 앱 사용/재생 시 재작동 · 최소 60초 간격" else "기기 날짜 기준, 완료 후 그날은 쉬어요", fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))
                Text("어디까지 멈출까?", Modifier.fillMaxWidth(), fontSize = 16.sp)
                val actionCount = listOf(s.pauseMedia, s.goHome, s.lockScreen).count { it }
                ActionCheck("미디어 일시정지", s.pauseMedia, !s.pauseMedia || actionCount > 1) { value ->
                    scope.launch { repository.setAction(ProtectionAction.MEDIA, value) }
                }
                ActionCheck("홈 화면으로 이동", s.goHome, !s.goHome || actionCount > 1) { value ->
                    scope.launch { repository.setAction(ProtectionAction.HOME, value) }
                }
                ActionCheck("화면 잠금", s.lockScreen, !s.lockScreen || actionCount > 1) { value ->
                    scope.launch { repository.setAction(ProtectionAction.LOCK, value) }
                }
                Text("한 개 이상 선택해요. 홈 이동만으로 모든 백그라운드 재생이 멈추지는 않아요.", fontSize = 12.sp)
                Spacer(Modifier.height(18.dp))
                Text(status, fontSize = 15.sp, color = accent)
                Text("현재 ${if (battery < 0) "확인 중" else "$battery%"}${if (plugged) " · 충전 연결" else ""}",
                    fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                Text("기기 시각 ${now.format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))} · ${ZoneId.systemDefault()}",
                    fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(24.dp))
                ProtectionDetails(history, s.lastResult,
                    "$diagnostics\n$evaluation\n접근성 연결 $connected / 미디어 연결 $mediaConnected", {
                        scope.launch { repository.clearHistory() }
                    }, {
                        reportText = diagnosticReport(activity, s, battery, plugged, accessibilityGranted,
                            mediaGranted, "$diagnostics\n$evaluation\n접근성 연결 $connected / 미디어 연결 $mediaConnected", history)
                    }, {
                        if (!openGuardianLink(activity, GUARDIAN_PRIVACY_URL))
                            transientMessage = "브라우저를 열지 못했어요. 문제 신고의 이메일로 문의해주세요."
                    })
                if (transientMessage.isNotBlank()) Text(transientMessage, fontSize = 13.sp)
                TextButton(onClick = { showTests = true }) { Text("테스트") }
                Text("선택한 보호 동작만 실행해요. 게임에 따라 백그라운드 동작이 남을 수 있어요.", fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                // 시각적으로 작은 연락처를 화면 맨 아래에 두되 누르는 영역은 충분히 확보한다.
                TextButton(onClick = {
                    if (!openGuardianLink(activity, "mailto:$GUARDIAN_SUPPORT_EMAIL"))
                        transientMessage = "메일 앱을 열지 못했어요. $GUARDIAN_SUPPORT_EMAIL 으로 문의해주세요."
                }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("문의: $GUARDIAN_SUPPORT_EMAIL", fontSize = 12.sp, color = accent)
                }
            }
            if (showTime) TimeSettingsDialog(s, { showTime = false }, { allDay, start, end ->
                scope.launch { repository.setSchedule(allDay, start, end) }; showTime = false
            })
            if (showPermissions) AlertDialog(onDismissRequest = { showPermissions = false },
                title = { Text(if (!accessibilityGranted || (s.pauseMedia && !mediaGranted)) "보호 기능을 연결해주세요" else "보호 권한 관리") }, text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("접근성은 자동 감시에, 미디어 접근은 재생 일시정지에 필요해요. 아래 토글을 누르면 켜는 순서를 볼 수 있어요.")
                        PermissionSwitchRow("접근성", accessibilityGranted,
                            if (connected) "서비스 연결됨" else "자동 감시에 필요해요") {
                            showPermissions = false; permissionDetail = "accessibility"
                        }
                        PermissionSwitchRow("미디어 접근", mediaGranted,
                            if (!s.pauseMedia) "현재 선택한 동작에는 필요 없어요"
                            else if (mediaConnected) "서비스 연결됨" else "미디어 일시정지에 필요해요") {
                            showPermissions = false; permissionDetail = "media"
                        }
                    }
                }, confirmButton = { TextButton(onClick = { showPermissions = false }) { Text("닫기") } })
            if (permissionDetail.isNotBlank()) AlertDialog(onDismissRequest = { permissionDetail = "" },
                title = { Text(if (permissionDetail == "accessibility") "접근성 켜는 방법" else "미디어 접근 켜는 방법") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (permissionDetail == "accessibility") {
                            Text("삼성 휴대폰 기준\n\n1. 아래 ‘설정 열기’를 누르세요.\n2. ‘설치된 앱’ 또는 ‘설치된 서비스’를 누르세요.\n3. ‘배터리 지킴이’를 선택하세요.\n4. ‘사용’을 켜고 시스템 안내를 확인하세요.\n5. 뒤로 가기로 앱에 돌아오세요.")
                            Spacer(Modifier.height(12.dp))
                            Text("자동 감시와 홈 이동·화면 잠금에 접근성을 사용해요. 통화·알람 등을 피하기 위해 현재 앱의 패키지 이름을 일시 확인해요. 화면 내용과 입력 내용은 읽거나 저장하지 않아요.", fontSize = 13.sp)
                        } else {
                            Text("1. 아래 ‘설정 열기’를 누르세요.\n2. 목록이 나오면 ‘배터리 지킴이’를 선택하세요.\n3. ‘알림 접근 허용’을 켜고 시스템 안내를 확인하세요.\n4. 뒤로 가기로 앱에 돌아오세요.")
                            Spacer(Modifier.height(12.dp))
                            Text("지원 앱의 재생을 일시정지하기 위해 알림 접근 권한을 사용해요. 알림 본문을 읽거나 저장·전송하지 않아요. 시스템에서는 광범위한 알림 접근 경고를 표시할 수 있어요.", fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("기기마다 메뉴 이름이 다를 수 있어요. 끄려면 같은 설정에서 사용을 해제하세요. 돌아오면 실제 허용 상태를 다시 확인해요.", fontSize = 13.sp)
                    }
                },
                confirmButton = { TextButton(onClick = {
                    val media = permissionDetail == "media"
                    permissionDetail = ""
                    if (!openPermissionSettings(activity, media))
                        transientMessage = "설정을 열지 못했어요. 휴대폰 설정에서 권한을 확인해주세요."
                }) { Text("설정 열기") } },
                dismissButton = { TextButton(onClick = { permissionDetail = "" }) { Text("닫기") } })
            if (showTests) TestDialog(s, diagnostics + "\n접근성 $connected / 알림 허용 $mediaGranted / 미디어 연결 $mediaConnected / 상세 감시 $monitoring\n$evaluation",
                { showTests = false }, { showTests = false; confirmTest = true },
                { showTests = false; confirmReset = true }, {
                    showTests = false
                    val requested = runCatching { vibrateDeferral(activity, test = true) }
                    vibrationReport = requested.fold(
                        onSuccess = { if (it) "350ms 진동 1회 요청 · 실제 진동 여부는 확인할 수 없어요"
                            else "진동 장치를 사용할 수 없어요" },
                        onFailure = { "진동 요청 실패 · ${it.javaClass.simpleName}" }
                    ) + "\n\n" + vibrationDiagnostics(activity)
                })
            if (reportText.isNotBlank()) ReportDialog(reportText, { reportText = "" }, {
                if (!shareGuardianReport(activity, reportText))
                    transientMessage = "공유 앱을 열지 못했어요. 진단 내용을 길게 눌러 복사할 수 있어요."
            }, {
                if (!openGuardianLink(activity, "mailto:$GUARDIAN_SUPPORT_EMAIL"))
                    transientMessage = "메일 앱을 열지 못했어요. $GUARDIAN_SUPPORT_EMAIL 으로 문의해주세요."
            })
            if (vibrationReport.isNotBlank()) AlertDialog(onDismissRequest = { vibrationReport = "" },
                title = { Text("진동 테스트 확인") }, text = {
                    Text(vibrationReport, modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()))
                }, confirmButton = { TextButton(onClick = {
                    runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)) }
                        .onFailure { transientMessage = "휴대폰 설정 → 소리 및 진동을 직접 열어주세요." }
                }) { Text("소리·진동 설정") } },
                dismissButton = { TextButton(onClick = { vibrationReport = "" }) { Text("닫기") } })
            if (confirmReset) AlertDialog(onDismissRequest = { confirmReset = false },
                title = { Text("자동 보호 재시험 준비") },
                text = { Text("자동 보호를 끄고 완료·실패 시도 이력만 지웁니다. 시간·잔량·권한은 유지합니다. 배터리를 100%로 돌리고 조건을 확인한 뒤 자동 보호를 직접 켜주세요.") },
                confirmButton = { TextButton(onClick = {
                    confirmReset = false
                    scope.launch {
                        val service = GuardianRuntime.service
                        if (service != null) service.resetForRetest() else repository.resetForRetest()
                        transientMessage = "재시험 준비 완료 · 자동 보호는 꺼져 있어요"
                    }
                }) { Text("보호 끄고 이력 초기화") } },
                dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("취소") } })
            if (confirmTest) AlertDialog(onDismissRequest = { confirmTest = false },
                title = { Text("실제 보호 동작 테스트") },
                text = { Text("현재 시간·잔량·충전·자동 보호 ON/OFF 조건을 무시하고, 5초 후 메인 화면에서 체크한 보호 동작만 실행합니다. 권한 연결과 통화·알람 회피 조건은 유지합니다. 화면을 떠나면 취소됩니다.${if (!ready) "\n먼저 권한을 연결해주세요." else ""}") },
                confirmButton = { TextButton(enabled = ready, onClick = { confirmTest = false; countdown = 5 }) { Text("5초 후 실행") } },
                dismissButton = { TextButton(onClick = { confirmTest = false }) { Text("취소") } })
            if (countdown > 0) AlertDialog(onDismissRequest = { countdown = 0 },
                title = { Text("${countdown}초 후 실제 보호 실행") }, text = { Text("이 테스트는 체크한 보호 동작을 실제 실행합니다.") },
                confirmButton = { TextButton(onClick = { countdown = 0 }) { Text("테스트 취소") } })
        }
    }
}

/** 복수 보호 동작을 체크한다. 마지막 동작은 해제하지 못하게 하여 무동작 ON 상태를 막는다. */
@Composable
private fun ActionCheck(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange, enabled = enabled)
        Text(label, fontSize = 15.sp)
    }
}

/** 알람처럼 오전/오후와 숫자를 고른다. 원형 시계판을 사용하지 않으며 저장 전까지는 미리보기다. */
@Composable
private fun TimeSettingsDialog(s: GuardianSettings, onDismiss: () -> Unit, onSave: (Boolean, Int, Int) -> Unit) {
    var allDay by remember { mutableStateOf(s.allDay) }
    var start by remember { mutableIntStateOf(s.startMinute) }
    var end by remember { mutableIntStateOf(s.endMinute) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("언제 지켜줄까?") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ActionCheck("24시간 항상 보호", allDay, true) { allDay = it }
            if (!allDay) {
                Text("오후 11시는 23시, 오전 11시는 11시예요.", fontSize = 12.sp)
                TimeNumberRow("시작", start) { start = it }
                TimeNumberRow("종료", end) { end = it }
                Text("빠른 선택", modifier = Modifier.padding(top = 12.dp))
                listOf(0 to 420, 1140 to 420, 1380 to 420).forEach { (a, b) ->
                    TextButton(onClick = { start = a; end = b }) { Text("${timeLabel(a)} ~ ${timeLabel(b)}") }
                }
                if (start == end) Text("같은 시각이면 24시간 항상 보호를 선택해주세요")
                else if (start > end) Text("종료는 다음 날 ${timeLabel(end)}예요", fontSize = 12.sp)
            } else Text("시각과 관계없이 배터리 조건을 확인해요. 충전 중 제외 조건은 유지돼요.")
        }
    }, confirmButton = { TextButton(enabled = allDay || start != end, onClick = { onSave(allDay, start, end) }) { Text("저장") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } })
}

/** 한 시각을 오전/오후 단일 선택과 시·분 숫자 목록으로 편집한다. 내부 저장은 24시간 분 단위다. */
@Composable
private fun TimeNumberRow(label: String, minute: Int, onChange: (Int) -> Unit) {
    val hour24 = minute / 60
    val isPm = hour24 >= 12
    val hour12 = if (hour24 % 12 == 0) 12 else hour24 % 12
    fun change(pm: Boolean = isPm, hour: Int = hour12, min: Int = minute % 60) {
        onChange(((hour % 12) + if (pm) 12 else 0) * 60 + min)
    }
    Text(label, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!isPm, { change(pm = false) }, label = { Text("오전") })
        FilterChip(isPm, { change(pm = true) }, label = { Text("오후") })
        NumberChoice("시", hour12, (1..12).toList()) { change(hour = it) }
        NumberChoice("분", minute % 60, (0..59).toList()) { change(min = it) }
    }
    Text("${timeLabel(minute)} (${String.format(Locale.KOREA, "%02d:%02d", hour24, minute % 60)})", fontSize = 12.sp)
}

/** 숫자 목록은 단일 선택이다. 오전/오후와 조합해 12시간/24시간 혼동을 줄인다. */
@Composable
private fun NumberChoice(label: String, value: Int, values: List<Int>, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("$value$label ▾") }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 240.dp)) {
            values.forEach { number ->
                DropdownMenuItem(text = { Text("$number$label") }, onClick = { expanded = false; onSelect(number) })
            }
        }
    }
}

/** 가상 조건을 순수 판단기에 전달한다. 실제 동작과 설정 변경은 발생하지 않는다. */
@Composable
private fun TestDialog(s: GuardianSettings, diagnostics: String, onDismiss: () -> Unit, onRealTest: () -> Unit, onReset: () -> Unit, onVibrationTest: () -> Unit) {
    var battery by remember { mutableIntStateOf(s.threshold) }
    var minute by remember { mutableIntStateOf(s.startMinute) }
    var plugged by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(true) }
    var alreadyRan by remember { mutableStateOf(false) }
    val now = LocalDateTime.now().withHour(minute / 60).withMinute(minute % 60)
    val simulated = s.copy(enabled = enabled, lastWindow = "", repeatArmed = true)
    val first = ProtectionEvaluator.evaluate(simulated, now, battery, plugged)
    val result = ProtectionEvaluator.evaluate(simulated.copy(lastWindow = if (alreadyRan) now.toLocalDate().toString() else "", repeatArmed = !alreadyRan), now, battery, plugged)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("가상 조건 테스트") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("현재 자동 평가 입력\n$diagnostics", fontSize = 12.sp)
            Text("실제 화면은 잠기지 않아요. 아래 값은 저장되지 않는 가상 값이에요.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("가상 보호 ON", Modifier.weight(1f)); Switch(enabled, { enabled = it })
            }
            Text("가상 잔량 $battery%")
            Slider(battery.toFloat(), { battery = it.toInt() }, valueRange = 0f..100f, steps = 99)
            Text("가상 시각 ${timeLabel(minute)}")
            Row {
                TextButton(onClick = { minute = s.startMinute }) { Text("시작") }
                TextButton(onClick = { minute = s.endMinute }) { Text("종료") }
                TextButton(onClick = { minute = 120 }) { Text("02:00") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("충전 연결", Modifier.weight(1f)); Switch(plugged, { plugged = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("완료 후 대기 상태", Modifier.weight(1f)); Switch(alreadyRan, { alreadyRan = it })
            }
            Text(if (result.shouldProtect) "판정: 보호 실행 대상" else "판정: ${result.message}")
            TextButton(onClick = onVibrationTest) { Text("진동 1회 테스트 (350ms)") }
            TextButton(onClick = onRealTest) { Text("실제 보호 테스트로 이동") }
            TextButton(onClick = onReset) { Text("자동 보호 재시험 준비") }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } })
}
