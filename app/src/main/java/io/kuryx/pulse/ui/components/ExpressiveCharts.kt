@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import io.kuryx.pulse.core.FrameTimeBucket
import java.util.Locale

data class ChartSeries(
    val label: String,
    val points: List<Double>,
    val color: Color,
    val unit: String = ""
)

@Composable
fun ExpressiveMetricTile(
    title: String,
    value: String,
    subtitle: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmallEmphasized.merge(
                    TextStyle(fontFeatureSettings = "tnum")
                ),
                color = accentColor,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
fun DualMetricSparkline(
    powerPoints: List<Double>,
    fpsPoints: List<Double>,
    modifier: Modifier = Modifier,
    heightDp: Int = 148,
    showFps: Boolean = true
) {
    val powerColor = MaterialTheme.colorScheme.primary
    val fpsColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDot(color = powerColor, label = "功耗 (W)")
                if (showFps) {
                    LegendDot(color = fpsColor, label = "帧率 (FPS)")
                }
            }
            val maxW = powerPoints.maxOrNull() ?: 0.0
            val maxFps = fpsPoints.maxOrNull() ?: 0.0
            Text(
                text = if (showFps) {
                    "峰值 ${"%.2f".format(maxW)}W · ${"%.0f".format(maxFps)}FPS"
                } else {
                    "峰值 ${"%.2f".format(maxW)}W"
                },
                style = MaterialTheme.typography.labelSmall.merge(
                    TextStyle(fontFeatureSettings = "tnum")
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp.dp)
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            for (i in 1..3) {
                val y = h * (i / 4f)
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx()
                )
            }

            if (powerPoints.size >= 2) {
                val maxPower = (powerPoints.maxOrNull() ?: 1.0).coerceAtLeast(2.0)
                val path = Path()
                val fillPath = Path()
                val stepX = w / (powerPoints.size - 1).coerceAtLeast(1)

                powerPoints.forEachIndexed { idx, value ->
                    val x = idx * stepX
                    val ratio = (value / maxPower).toFloat().coerceIn(0f, 1f)
                    val y = h - ratio * (h * 0.86f) - h * 0.07f
                    if (idx == 0) {
                        path.moveTo(x, y)
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                    } else {
                        path.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (idx == powerPoints.lastIndex) {
                        fillPath.lineTo(x, h)
                        fillPath.close()
                    }
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            powerColor.copy(alpha = 0.28f),
                            powerColor.copy(alpha = 0.0f)
                        )
                    )
                )
                drawPath(
                    path = path,
                    color = powerColor,
                    style = Stroke(
                        width = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            if (showFps && fpsPoints.size >= 2) {
                val maxFps = (fpsPoints.maxOrNull() ?: 60.0).coerceAtLeast(60.0)
                val fpsPath = Path()
                val stepX = w / (fpsPoints.size - 1).coerceAtLeast(1)
                fpsPoints.forEachIndexed { idx, value ->
                    val x = idx * stepX
                    val ratio = (value / maxFps).toFloat().coerceIn(0f, 1f)
                    val y = h - ratio * (h * 0.86f) - h * 0.07f
                    if (idx == 0) fpsPath.moveTo(x, y) else fpsPath.lineTo(x, y)
                }
                drawPath(
                    path = fpsPath,
                    color = fpsColor,
                    style = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

@Composable
fun MultiSeriesChart(
    series: List<ChartSeries>,
    modifier: Modifier = Modifier,
    heightDp: Int = 136,
    sharedScale: Boolean = true,
    minScaleFloor: Double = 1.0,
    showZeroBaseline: Boolean = false
) {
    val active = series.filter { it.points.size >= 2 }
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        active.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                rowItems.forEach { s ->
                    val maxVal = s.points.maxOrNull() ?: 0.0
                    val avgVal = s.points.average()
                    val summaryLabel = "${s.label} ${formatSeriesVal(avgVal)}/${formatSeriesVal(maxVal)}${s.unit}"
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Canvas(modifier = Modifier.size(8.dp)) {
                            drawCircle(color = s.color)
                        }
                        Text(
                            text = summaryLabel,
                            style = MaterialTheme.typography.labelSmall.merge(
                                TextStyle(fontFeatureSettings = "tnum")
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp.dp)
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f || active.isEmpty()) return@Canvas

            for (i in 1..3) {
                val y = h * (i / 4f)
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val globalRawMax = active.maxOfOrNull { it.points.maxOrNull() ?: 0.0 } ?: minScaleFloor
            val globalMin = if (showZeroBaseline) {
                0.0
            } else {
                val rawMin = active.minOfOrNull { it.points.minOrNull() ?: 0.0 } ?: 0.0
                (rawMin - minScaleFloor * 0.2).coerceAtLeast(0.0)
            }
            val globalMax = maxOf(globalRawMax, globalMin + minScaleFloor)

            active.forEachIndexed { idx, s ->
                val minVal = if (sharedScale) {
                    globalMin
                } else if (showZeroBaseline) {
                    0.0
                } else {
                    val rMin = s.points.minOrNull() ?: 0.0
                    (rMin - minScaleFloor * 0.2).coerceAtLeast(0.0)
                }
                val maxVal = if (sharedScale) {
                    globalMax
                } else {
                    maxOf(s.points.maxOrNull() ?: 0.0, minVal + minScaleFloor)
                }
                val span = (maxVal - minVal).coerceAtLeast(1e-3)
                val stepX = w / (s.points.size - 1).coerceAtLeast(1)

                val linePath = Path()
                val fillPath = if (active.size <= 2 && idx == 0) Path() else null

                s.points.forEachIndexed { pIdx, v ->
                    val x = pIdx * stepX
                    val ratio = ((v - minVal) / span).toFloat().coerceIn(0f, 1f)
                    val y = h - ratio * (h * 0.86f) - h * 0.07f
                    if (pIdx == 0) {
                        linePath.moveTo(x, y)
                        fillPath?.moveTo(x, h)
                        fillPath?.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath?.lineTo(x, y)
                    }
                    if (pIdx == s.points.lastIndex) {
                        fillPath?.lineTo(x, h)
                        fillPath?.close()
                    }
                }

                if (fillPath != null) {
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                s.color.copy(alpha = 0.22f),
                                s.color.copy(alpha = 0.0f)
                            )
                        )
                    )
                }
                drawPath(
                    path = linePath,
                    color = s.color,
                    style = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

private fun formatSeriesVal(v: Double): String {
    return when {
        v >= 100.0 -> String.format(Locale.US, "%.0f", v)
        v >= 10.0 -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.2f", v)
    }
}

@Composable
fun FrameTimeDistributionBar(
    buckets: List<FrameTimeBucket>,
    modifier: Modifier = Modifier
) {
    if (buckets.isEmpty()) return
    val colors = listOf(
        Color(0xFF34D399),
        Color(0xFF2DD4BF),
        MaterialTheme.colorScheme.primary,
        Color(0xFFFBBF24),
        Color(0xFFFB923C),
        Color(0xFFEF5350)
    )
    val nonZero = buckets.mapIndexedNotNull { idx, b ->
        if (b.ratioPct > 0.0) idx to b else null
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (nonZero.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp)),
                horizontalArrangement = Arrangement.spacedBy(1.5.dp)
            ) {
                nonZero.forEach { (idx, b) ->
                    Box(
                        modifier = Modifier
                            .weight(b.ratioPct.toFloat().coerceAtLeast(0.5f))
                            .fillMaxHeight()
                            .background(colors[idx % colors.size])
                    )
                }
            }
        }

        buckets.chunked(2).forEachIndexed { rowIdx, pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEachIndexed { colIdx, b ->
                    val colorIdx = rowIdx * 2 + colIdx
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Canvas(modifier = Modifier.size(8.dp)) {
                            drawCircle(color = colors[colorIdx % colors.size])
                        }
                        Text(
                            text = String.format(Locale.US, "%s %.1f%% (%d)", b.label, b.ratioPct, b.count),
                            style = MaterialTheme.typography.labelSmall.merge(
                                TextStyle(fontFeatureSettings = "tnum")
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(8.dp)) {
            drawCircle(color = color)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
