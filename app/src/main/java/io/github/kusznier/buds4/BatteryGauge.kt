package io.github.kusznier.buds4

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class BudPart { LEFT, RIGHT, CASE }

private const val ARC_START = 135f
private const val ARC_SWEEP = 270f
private const val LOW_BATTERY = 20

/**
 * A drawn earbud or case inside a 270° battery ring, with the level and a label below.
 * [level] null means not reported yet: the ring stays empty and the value shows a dash.
 */
@Composable
fun BatteryGauge(
    part: BudPart,
    level: Int?,
    label: String,
    modifier: Modifier = Modifier,
    gaugeSize: Dp = 96.dp,
    showText: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val track = colors.surfaceVariant
    val fill = if (level != null && level <= LOW_BATTERY) colors.error else colors.primary
    val body = colors.onSurface.copy(alpha = if (level == null) 0.35f else 0.85f)
    val seam = colors.surfaceContainerLow
    val led = if (level == null) body else fill
    val progress by animateFloatAsState(
        targetValue = (level ?: 0) / 100f,
        animationSpec = tween(durationMillis = 700),
        label = "battery",
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(gaugeSize)) {
            val stroke = gaugeSize.toPx() * 0.07f
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = track,
                startAngle = ARC_START,
                sweepAngle = ARC_SWEEP,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (level != null && progress > 0f) {
                drawArc(
                    color = fill,
                    startAngle = ARC_START,
                    sweepAngle = ARC_SWEEP * progress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            when (part) {
                BudPart.LEFT -> drawBud(body, mirrored = false)
                BudPart.RIGHT -> drawBud(body, mirrored = true)
                BudPart.CASE -> drawCase(body, seam, led)
            }
        }
        if (showText) {
            Text(
                text = level?.let { "$it%" } ?: "–",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** Stem-style earbud: round head with an ear tip, stem pointing down. Units are 1/96 of the canvas. */
private fun DrawScope.drawBud(color: Color, mirrored: Boolean) {
    val u = size.minDimension / 96f
    val dir = if (mirrored) -1f else 1f
    val c = center
    // Ear tip, towards the outside.
    drawCircle(
        color = color.copy(alpha = color.alpha * 0.6f),
        radius = 8f * u,
        center = Offset(c.x - 14f * u * dir, c.y - 12f * u),
    )
    // Head.
    drawCircle(
        color = color,
        radius = 14f * u,
        center = Offset(c.x - 3f * u * dir, c.y - 9f * u),
    )
    // Stem.
    val stemWidth = 9f * u
    val stemHeight = 30f * u
    drawRoundRect(
        color = color,
        topLeft = Offset(c.x + 6f * u * dir - stemWidth / 2, c.y - 6f * u),
        size = Size(stemWidth, stemHeight),
        cornerRadius = CornerRadius(stemWidth / 2),
    )
}

/** Pebble-shaped case with a lid seam and a status LED. */
private fun DrawScope.drawCase(color: Color, seam: Color, led: Color) {
    val u = size.minDimension / 96f
    val width = 48f * u
    val height = 36f * u
    val topLeft = Offset(center.x - width / 2, center.y - height / 2)
    drawRoundRect(
        color = color,
        topLeft = topLeft,
        size = Size(width, height),
        cornerRadius = CornerRadius(16f * u),
    )
    val seamY = topLeft.y + height * 0.36f
    drawLine(
        color = seam,
        start = Offset(topLeft.x + 2f * u, seamY),
        end = Offset(topLeft.x + width - 2f * u, seamY),
        strokeWidth = 2f * u,
    )
    drawCircle(
        color = seam,
        radius = 3.5f * u,
        center = Offset(center.x, topLeft.y + height * 0.68f),
    )
    drawCircle(
        color = led,
        radius = 2.2f * u,
        center = Offset(center.x, topLeft.y + height * 0.68f),
    )
}
