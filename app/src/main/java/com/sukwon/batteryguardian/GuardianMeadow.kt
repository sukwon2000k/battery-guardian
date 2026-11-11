package com.sukwon.batteryguardian

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * 자동 보호 ON일 때 기존 잠자는 양·밤하늘·별·풀밭을 정적으로 그린다.
 * 입력/반환값은 없는 화면 함수다. 시간 상태, 프레임 반복, 화면 감시 수신기를 사용하지 않는다.
 * 파일명은 이전 버전과 같게 유지해 덮어쓰는 것만으로 기존 애니메이션 코드를 제거한다.
 */
@Composable
internal fun GuardianNightMeadow() {
    val sheep = ImageBitmap.imageResource(R.drawable.sheep_sleeping)
    val stars = remember { List(15) { i -> Offset(22f + (i * 83 % 315), 19f + (i * 29 % 90)) } }
    val sky = remember { Brush.verticalGradient(listOf(Color(0xFF132037), Color(0xFF232B35))) }
    Canvas(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(20.dp))
        .semantics { contentDescription = "별이 뜬 풀밭에서 잠든 양" }) {
        drawRect(sky)
        val factor = min(size.width / 360f, size.height / 240f)
        withTransform({
            translate((size.width - 360f * factor) / 2f, (size.height - 240f * factor) / 2f)
            scale(factor, factor, Offset.Zero)
        }) {
            val starColor = Color(0xFFFFE6AD).copy(alpha = 0.8f)
            stars.forEachIndexed { i, point ->
                drawCircle(starColor, if (i % 4 == 0) 1.8f else 1f, point)
                if (i % 4 == 0) {
                    drawLine(starColor, point - Offset(3.5f, 0f), point + Offset(3.5f, 0f), 0.9f)
                    drawLine(starColor, point - Offset(0f, 3.5f), point + Offset(0f, 3.5f), 0.9f)
                }
            }
            drawNightHills()
            drawStillGrass(foreground = false)
            // 기존 PNG를 사용하므로 잠자는 양의 그림체는 바뀌지 않는다.
            drawImage(sheep, dstOffset = IntOffset(76, 51), dstSize = IntSize(208, 208), filterQuality = FilterQuality.Medium)
            drawStillGrass(foreground = true)
        }
    }
}

/** 밤 풍경의 두 겹 언덕을 앱 배경과 같은 남색으로 부드럽게 이어 그린다. */
private fun DrawScope.drawNightHills() {
    val back = Path().apply {
        moveTo(0f, 172f); cubicTo(85f, 126f, 185f, 189f, 270f, 159f)
        cubicTo(310f, 149f, 344f, 165f, 360f, 156f); lineTo(360f, 240f); lineTo(0f, 240f); close()
    }
    drawPath(back, Color(0xFF354C43))
    val front = Path().apply {
        moveTo(0f, 191f); cubicTo(90f, 153f, 216f, 207f, 360f, 177f)
        lineTo(360f, 240f); lineTo(0f, 240f); close()
    }
    drawPath(front, Brush.verticalGradient(listOf(Color(0xFF41594C), Color(0xFF232B35)),
        startY = 175f, endY = 240f))
}

/** 고정된 위치의 풀잎을 그린다. foreground=true면 양 얼굴을 가리지 않는 가장자리만 그린다. */
private fun DrawScope.drawStillGrass(foreground: Boolean) {
    val color = Color(0xFF90A578).copy(alpha = 0.65f)
    val path = Path()
    repeat(if (foreground) 8 else 21) { i ->
        val x = if (foreground) (if (i < 4) 15f + i * 14 else 295f + (i - 4) * 14) else 10f + (i * 47 % 340)
        val y = if (foreground) 220f + (i * 7 % 15) else 181f + (i * 13 % 30)
        repeat(3) { blade ->
            val dx = (blade - 1) * 4f
            path.reset(); path.moveTo(x, y)
            path.quadraticBezierTo(x + dx, y - 4f, x + dx * 1.6f, y - 9f - blade)
            drawPath(path, color, style = Stroke(width = 1.7f, cap = StrokeCap.Round))
        }
    }
}
