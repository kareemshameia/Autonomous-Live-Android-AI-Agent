package com.skydroid.agent.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.skydroid.agent.engine.HighlightTarget

/**
 * Full-screen non-touch-blocking visual halo rendered over the target Rect or (x, y) point
 * for 150 ms immediately prior to every autonomous click/tap/drag action.
 */
@Composable
fun HighlightCanvas(
    target: HighlightTarget?,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val outerGlow = MaterialTheme.colorScheme.onPrimaryContainer
    val progress = remember(target?.id) { Animatable(0f) }

    LaunchedEffect(target?.id) {
        if (target != null) {
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
            )
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        if (target == null) return@Canvas
        val p = progress.value
        val alpha = (1f - (p * 0.45f)).coerceIn(0.25f, 1f)

        val rect = target.rect
        if (rect != null) {
            val expand = (1f - p) * 14.dp.toPx()
            val left = (rect.left - expand).coerceAtLeast(0f)
            val top = (rect.top - expand).coerceAtLeast(0f)
            val w = (rect.width() + expand * 2f).coerceAtLeast(12f)
            val h = (rect.height() + expand * 2f).coerceAtLeast(12f)

            drawRoundRect(
                color = accent.copy(alpha = 0.20f * alpha),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
            )
            drawRoundRect(
                color = outerGlow.copy(alpha = alpha),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                style = Stroke(width = 3.dp.toPx())
            )
        } else if (target.pointX != null && target.pointY != null) {
            val center = Offset(target.pointX, target.pointY)
            val outerRadius = (18.dp.toPx() + p * 26.dp.toPx())
            val innerRadius = 8.dp.toPx()

            drawCircle(
                color = accent.copy(alpha = 0.25f * alpha),
                radius = outerRadius,
                center = center
            )
            drawCircle(
                color = outerGlow.copy(alpha = alpha),
                radius = outerRadius,
                center = center,
                style = Stroke(width = 2.5.dp.toPx())
            )
            drawCircle(
                color = accent,
                radius = innerRadius,
                center = center
            )
        }
    }
}
