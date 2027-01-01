package io.github.wxmyyds.proxylink

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

private const val WINDOW = 60

internal fun Density.uploadDash(): PathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))

@Composable
internal fun TrafficPlot(
    modifier: Modifier, samples: List<Traffic>, age: Int?, paused: Boolean, background: Color,
    download: Color, upload: Color, inspect: (Int?) -> Unit,
) {
    val available = samples.lastIndex.coerceIn(0, WINDOW)
    val index = samples.lastIndex - (age ?: 0)
    val controls = if (samples.isEmpty()) Modifier else Modifier
        .semantics {
            contentDescription = "查看过去一分钟的速率"
            val point = samples[index]
            val time = when {
                age != null && age > 0 -> "$age 秒前"
                paused -> "暂停处"
                else -> "现在"
            }
            stateDescription = "$time，下载 ${bytes(point.down)}/s，上传 ${bytes(point.up)}/s"
            if (available > 0) {
                progressBarRangeInfo = ProgressBarRangeInfo((available - (age ?: 0)).toFloat(),
                    0f..available.toFloat(), available - 1)
                setProgress { value ->
                    val next = available - value.roundToInt().coerceIn(0, available)
                    inspect(next.takeIf { it > 0 })
                    true
                }
            }
        }
        .onFocusChanged { if (!it.isFocused) inspect(null) }
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            val next = when (event.key) {
                Key.DirectionLeft, Key.DirectionDown -> (age ?: 0) + 1
                Key.DirectionRight, Key.DirectionUp -> (age ?: 0) - 1
                Key.MoveHome -> available
                Key.MoveEnd, Key.Escape -> 0
                else -> return@onKeyEvent false
            }
            inspect(next.coerceIn(0, available).takeIf { it > 0 })
            true
        }.focusable()
        .pointerInput(available, paused) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fun locate(x: Float) = inspect(((1f - x / size.width) * WINDOW).roundToInt().coerceIn(0, available))
                try {
                    locate(down.position.x)
                    var horizontal = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed || change.isConsumed) break
                        val delta = change.position - down.position
                        if (!horizontal) {
                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                            // Leave vertical gestures to the app bar and scrolling list.
                            if (abs(delta.y) >= abs(delta.x)) break
                            horizontal = true
                        }
                        change.consume()
                        locate(change.position.x)
                    }
                } finally { inspect(null) }
            }
        }
    val ceiling = samples.maxOfOrNull { maxOf(it.up, it.down) }?.coerceAtLeast(1L) ?: 1L
    val shift = rememberSampleShift(samples, paused || age != null)
    Canvas(modifier.then(controls)) {
        val grid = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))
        for (i in 0..2) {
            val y = size.height * i / 2f
            drawLine(download.copy(alpha = .18f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = grid)
        }
        if (samples.isEmpty()) return@Canvas
        val step = size.width / WINDOW
        fun y(value: Long) = size.height * (.95f - .87f * value.coerceAtLeast(0L) / ceiling)
        clipRect {
            val start = size.width - step * (samples.lastIndex - shift.value)
            curve(samples.size, start, step, download, 2.5.dp, fill = true) { y(samples[it].down) }
            curve(samples.size, start, step, upload, 2.dp, dashed = true) { y(samples[it].up) }
        }
        val x = size.width - step * (age ?: 0)
        if (age != null) drawLine(download.copy(alpha = .7f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        fun point(value: Long, color: Color) {
            val center = Offset(x, y(value))
            drawCircle(background, 5.dp.toPx(), center)
            drawCircle(color, 3.dp.toPx(), center)
        }
        point(samples[index].down, download)
        point(samples[index].up, upload)
    }
}

@Composable
internal fun ConnectionsPlot(samples: List<Resources>, width: Dp) {
    val color = MaterialTheme.colorScheme.primary
    val peak = samples.maxOf { it.connections }.coerceAtLeast(1)
    Canvas(Modifier.size((width * .14f).coerceIn(42.dp, 68.dp), 28.dp)) {
        val step = size.width / WINDOW
        clipRect {
            curve(samples.size, size.width - samples.lastIndex * step, step, color, 1.75.dp) {
                size.height * (.95f - .87f * samples[it].connections / peak)
            }
        }
    }
}

// The extra sample sits beyond the left edge while the next second scrolls into view.
@Composable
private fun rememberSampleShift(samples: List<Traffic>, fixed: Boolean): State<Float> {
    val shift = remember(fixed) { Animatable(0f) }
    LaunchedEffect(shift, samples) {
        if (!fixed && samples.size > WINDOW + 1) {
            shift.snapTo(1f)
            shift.animateTo(0f, tween(900, easing = LinearEasing))
        }
    }
    return shift.asState()
}

private inline fun DrawScope.curve(
    count: Int, start: Float, step: Float, color: Color, width: Dp,
    dashed: Boolean = false, fill: Boolean = false, height: (Int) -> Float,
) {
    if (count < 2) return
    val path = Path()
    var previous = height(0)
    path.moveTo(start, previous)
    for (i in 1 until count) {
        val x = (start + step * i).coerceAtMost(size.width)
        val dx = (x - (start + step * (i - 1))).coerceAtLeast(0f)
        val y = height(i)
        path.cubicTo(x - dx * .55f, previous, x - dx * .45f, y, x, y)
        previous = y
    }
    drawPath(path, color, style = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
        pathEffect = if (dashed) uploadDash() else null))
    if (fill) {
        path.lineTo(size.width, size.height)
        path.lineTo(start, size.height)
        path.close()
        drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = .28f), color.copy(alpha = .015f))))
    }
}
