package com.sukwon.batteryguardian

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 입력한 context의 시스템 접근성 목록에서 우리 서비스의 허용 상태를 반환한다.
 * 실제 연결 여부와 구분하므로 ON인데 서비스가 아직 연결 중인 상태도 정확히 표시한다.
 * 시스템 조회가 실패하면 허용된 것으로 추측하지 않고 false를 반환한다.
 */
internal fun hasAccessibilityAccess(context: Context): Boolean = runCatching {
    val manager = context.getSystemService(AccessibilityManager::class.java) ?: return@runCatching false
    val target = ComponentName(context, ProtectionService::class.java)
    manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
        val info = it.resolveInfo.serviceInfo
        ComponentName(info.packageName, info.name) == target
    }
}.getOrDefault(false)

/**
 * label과 실제 허용 상태를 표시하고 누르면 onOpen으로 설정 안내를 연다. 반환값은 없다.
 * 토글을 눌렀다고 권한이 바뀐 것으로 표시하지 않는다. ON/OFF 변경은 시스템 설정에서만 한다.
 * 행 전체를 하나의 스위치로 제공해 글씨와 토글 모두 같은 동작을 하게 한다.
 */
@Composable
internal fun PermissionSwitchRow(label: String, granted: Boolean, detail: String, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = granted, role = Role.Switch,
            onValueChange = { onOpen() }).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("$label: ${if (granted) "ON" else "OFF"}", fontSize = 17.sp)
            Text(detail, fontSize = 12.sp)
        }
        Switch(checked = granted, onCheckedChange = null)
    }
}

/**
 * media가 true면 알림 접근, false면 접근성 설정을 연다. 열기에 성공하면 true를 반환한다.
 * Android 11 이상은 우리 알림 접근 상세 화면을 우선 사용하고, 미지원 기기는 목록으로 이동한다.
 * 권한 팝업을 대신 승인하거나 접근성을 자동으로 켜는 기능은 사용하지 않는다.
 */
internal fun openPermissionSettings(context: Context, media: Boolean): Boolean {
    val candidates = mutableListOf<Intent>()
    if (media && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        candidates += Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            ComponentName(context, MediaAccessService::class.java).flattenToString()
        )
    }
    candidates += Intent(if (media) Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
        else Settings.ACTION_ACCESSIBILITY_SETTINGS)
    for (intent in candidates) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // 제조사에서 상세 화면을 제공하지 않으면 다음 후보인 설정 목록을 연다.
        } catch (_: SecurityException) {
            // 제조사 권한 제한으로 상세 화면이 막혀도 표준 목록은 다시 시도한다.
        }
    }
    return false
}
