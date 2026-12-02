package io.github.kusznier.buds4

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class BudPart { LEFT, RIGHT, CASE }

private const val LOW_BATTERY = 20

/**
 * A full battery ring with a drawn earbud or case inside, the level below and a caption
 * (e.g. "Left, in ear"). A null [level] leaves the ring empty and shows a dash.
 */
@Composable
fun BudRing(
    part: BudPart,
    level: Level?,
    caption: String,
    modifier: Modifier = Modifier,
    ringSize: Dp = 76.dp,
    showText: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val track = colors.surfaceContainerHigh
    val percent = level?.percent
    val fill = when {
        percent == null -> track
        percent <= LOW_BATTERY -> colors.error
        else -> colors.onSurface
    }
    val glyph = colors.onSurface.copy(alpha = if (level == null) 0.35f else 0.9f)
    val cutout = colors.surfaceContainer
    val progress by animateFloatAsState(
        targetValue = (percent ?: 0) / 100f,
        animationSpec = tween(durationMillis = 700),
        label = "battery",
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(ringSize)) {
            val stroke = size.minDimension * 0.075f
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = track,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke),
            )
            if (percent != null && progress > 0f) {
                drawArc(
                    color = fill,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            when (part) {
                BudPart.LEFT -> drawBud(glyph, mirrored = false)
                BudPart.RIGHT -> drawBud(glyph, mirrored = true)
                BudPart.CASE -> drawCase(glyph, cutout)
            }
        }
        if (showText) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (level?.charging == true) {
                    Icon(
                        painterResource(R.drawable.ic_bolt),
                        contentDescription = stringResource(R.string.charging),
                        tint = colors.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = percent?.let { "$it%" } ?: "–",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Stem-style earbud: round head with an ear tip, stem pointing down. Sized to sit inside the ring. */
private fun DrawScope.drawBud(color: Color, mirrored: Boolean) {
    val u = size.minDimension / 96f * 0.8f
    val dir = if (mirrored) -1f else 1f
    val c = center
    drawCircle(
        color = color.copy(alpha = color.alpha * 0.6f),
        radius = 8f * u,
        center = Offset(c.x - 14f * u * dir, c.y - 12f * u),
    )
    drawCircle(
        color = color,
        radius = 14f * u,
        center = Offset(c.x - 3f * u * dir, c.y - 9f * u),
    )
    val stemWidth = 9f * u
    val stemHeight = 30f * u
    drawRoundRect(
        color = color,
        topLeft = Offset(c.x + 6f * u * dir - stemWidth / 2, c.y - 6f * u),
        size = Size(stemWidth, stemHeight),
        cornerRadius = CornerRadius(stemWidth / 2),
    )
}

/** Pebble-shaped case with a lid seam. */
private fun DrawScope.drawCase(color: Color, seam: Color) {
    val u = size.minDimension / 96f * 0.8f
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
        strokeWidth = 2.5f * u,
    )
}
