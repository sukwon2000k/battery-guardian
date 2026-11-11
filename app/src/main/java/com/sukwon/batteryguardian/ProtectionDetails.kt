package com.sukwon.batteryguardian

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val GUARDIAN_PRIVACY_URL = "https://battery-guardian-privacy.broaddeer.chatgpt.site/"
internal const val GUARDIAN_SUPPORT_EMAIL = "lgw2002k@naver.com"

/** 기록의 실제 시각을 기기 시간대로 표시한다. 잘못된 시각도 UI가 중단되지 않게 한다. */
internal fun historyTime(at: Long): String = runCatching {
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MM/dd HH:mm:ss"))
}.getOrDefault("시각 확인 불가")

/** 버전·모델·설정·최근 5개 보호 기록만 텍스트로 만든다. 서버 전송이나 기기 식별자 수집은 없다. */
@Suppress("DEPRECATION")
internal fun diagnosticReport(context: Context, s: GuardianSettings, battery: Int, plugged: Boolean,
                              access: Boolean, media: Boolean, diagnostics: String,
                              history: List<ProtectionHistoryEntry>): String {
    val version = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrDefault("확인 불가")
    return buildString {
        appendLine("배터리 지킴이 문제 신고")
        appendLine("문제 상황을 여기에 적어주세요:")
        appendLine()
        appendLine("앱 $version / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("기기 ${Build.MANUFACTURER} ${Build.MODEL} / 시간대 ${ZoneId.systemDefault()}")
        appendLine("자동 보호 ${s.enabled} / 24시간 ${s.allDay} / 시간(분) ${s.startMinute}~${s.endMinute}")
        appendLine("기준 ${s.threshold}% / 잔량 $battery / 충전 $plugged / 반복 ${s.repeatAllowed}")
        appendLine("선택 미디어 ${s.pauseMedia} / 홈 ${s.goHome} / 잠금 ${s.lockScreen}")
        appendLine("접근성 허용 $access / 미디어 허용 $media")
        appendLine("현재 진단: ${diagnostics.take(2000)}")
        appendLine(vibrationDiagnostics(context))
        appendLine("최근 보호 기록 (최대 5개):")
        history.take(5).forEach { appendLine("${historyTime(it.atMillis)} [${it.kind}] ${it.summary}\n${it.detail}") }
        if (history.isEmpty()) appendLine(s.lastResult.take(2000))
    }
}

/** 사용자가 누른 외부 링크를 연다. 앱이 없으면 false를 반환하며 자동 전송하지 않는다. */
internal fun openGuardianLink(context: Context, url: String): Boolean = runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}.isSuccess

/** 미리 확인한 진단 내용을 Android 공유 선택창에 넘긴다. 사용자가 전송 앱과 대상을 결정한다. */
internal fun shareGuardianReport(context: Context, report: String): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "배터리 지킴이 문제 신고")
        putExtra(Intent.EXTRA_EMAIL, arrayOf(GUARDIAN_SUPPORT_EMAIL))
        putExtra(Intent.EXTRA_TEXT, report)
    }
    context.startActivity(Intent.createChooser(intent, "진단 내용 공유"))
}.isSuccess

/** 마지막 결과를 짧게 보여주고 상세 로그와 최근 30개 기록은 필요할 때만 펼친다. */
@Composable
internal fun ProtectionDetails(history: List<ProtectionHistoryEntry>, legacyResult: String,
                               diagnostics: String, onClear: () -> Unit, onReport: () -> Unit,
                               onPrivacy: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ProtectionHistoryEntry?>(null) }
    val latest = history.firstOrNull()
    Text(if (latest != null) "${historyTime(latest.atMillis)} · ${latest.kind}" else "최근 보호 결과",
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Text(latest?.summary ?: if (legacyResult.startsWith("[")) "이전 기록이 있어요 · 상세 보기에서 확인해주세요" else legacyResult,
        fontSize = 14.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "상세 접기" else "상세 보기") }
        TextButton(onClick = { showHistory = true }) { Text("최근 기록 (${history.size})") }
    }
    if (expanded) SelectionContainer {
        Text("${latest?.detail ?: legacyResult}\n\n현재 진단\n$diagnostics", fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onReport) { Text("문제 신고") }
        TextButton(onClick = onPrivacy) { Text("개인정보처리방침") }
    }
    if (showHistory) AlertDialog(onDismissRequest = { showHistory = false }, title = { Text("최근 보호 기록") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text("이 업데이트 이후의 최근 30개를 기기에 보관해요. 항목을 누르면 상세 내용을 볼 수 있어요.", fontSize = 12.sp)
                if (history.isEmpty()) Text("아직 저장된 기록이 없어요.")
                history.forEach { entry ->
                    TextButton(onClick = { selected = entry; showHistory = false }) {
                        Column(Modifier.fillMaxWidth()) {
                            Text("${historyTime(entry.atMillis)} · ${entry.kind}", fontWeight = FontWeight.SemiBold)
                            Text(entry.summary, fontSize = 13.sp)
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { showHistory = false }) { Text("닫기") } },
        dismissButton = { TextButton(enabled = history.isNotEmpty(), onClick = {
            showHistory = false; confirmClear = true
        }) { Text("기록 삭제") } })
    selected?.let { entry ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(entry.kind) }, text = {
            SelectionContainer { Text("${historyTime(entry.atMillis)}\n${entry.summary}\n\n${entry.detail}",
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) }
        }, confirmButton = { TextButton(onClick = { selected = null; showHistory = true }) { Text("목록으로") } })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("최근 기록을 삭제할까요?") },
        text = { Text("표시용 기록만 삭제해요. 보호 설정, 오늘 완료 여부와 실패 시도 제한은 유지해요.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text("삭제") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("취소") } })
}

/** 전송 전 진단 내용 전체를 확인한다. 공유 버튼은 선택창을 열 뿐 메일을 자동 발송하지 않는다. */
@Composable
internal fun ReportDialog(report: String, onDismiss: () -> Unit, onShare: () -> Unit, onEmail: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("문제 신고 내용 확인") }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            Text("기기 모델·버전·설정·최근 기록 5개가 포함돼요. 개인정보가 있으면 공유 앱에서 지우고 보내주세요. 자동 전송하지 않아요.", fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            SelectionContainer { Text(report, fontSize = 12.sp) }
            TextButton(onClick = onEmail) { Text("기록 없이 메일로 문의") }
            Text(GUARDIAN_SUPPORT_EMAIL, fontSize = 13.sp)
        }
    }, confirmButton = { TextButton(onClick = onShare) { Text("확인 후 공유") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } })
}
