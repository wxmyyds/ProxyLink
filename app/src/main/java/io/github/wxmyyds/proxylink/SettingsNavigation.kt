package io.github.wxmyyds.proxylink

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// A drag is visual only. On commit, freeze it and let the page transition take over;
// even a gesture at 100% must not fade the page before the system confirms back.
private class BackDrag {
    val progress = Animatable(0f)
    var fromLeft by mutableStateOf(false)
    var travelY by mutableFloatStateOf(0f)
    val previewing by derivedStateOf { progress.value > 0f }
}

@Composable
internal fun SettingsNavigation(
    detail: SettingsDetail?, predictive: Boolean, onBack: () -> Unit,
    content: @Composable (SettingsDetail?) -> Unit,
) {
    val pages = updateTransition(detail, label = "settings")
    val depth by pages.animateFloat(transitionSpec = {
        if (targetState == null) tween(210, easing = LinearOutSlowInEasing) else tween(280)
    }, label = "detail depth") { if (it == null) 0f else 1f }
    val shown = detail ?: pages.currentState
    val drag = remember(shown) { BackDrag() }
    val scope = rememberCoroutineScope()
    val selected by rememberUpdatedState(detail)
    val preview = supportsPredictiveBack && predictive
    // Register before content so a dirty controller form can consume back first.
    PredictiveBackHandler(enabled = detail != null) { events ->
        var originY: Float? = null
        try {
            events.collect { event ->
                if (preview) {
                    val start = originY ?: event.touchY.also { originY = it }
                    drag.fromLeft = event.swipeEdge == BackEventCompat.EDGE_LEFT
                    drag.travelY = event.touchY - start
                    drag.progress.snapTo(event.progress.coerceIn(0f, 1f))
                }
            }
        } catch (cancelled: CancellationException) {
            // The gesture collector itself is cancelled. A new snapTo interrupts this return.
            if (drag.previewing) scope.launch { drag.progress.animateTo(0f, tween(190)) }
            throw cancelled
        }
        if (detail != null && selected == detail) onBack()
    }

    val backdrop = lerp(MaterialTheme.colorScheme.surfaceContainerHighest, Color.Black, .24f)
    Box(Modifier.fillMaxSize().background(backdrop)) {
        // Keep the actual pager, its scroll position and navigation bar together in one layer.
        if (detail == null || pages.currentState == null || drag.previewing) {
            Box(routeLayer(detail == null).graphicsLayer {
                val retreat = depth * (1f - .5f * drag.progress.value)
                scaleX = 1f - .042f * retreat
                scaleY = scaleX
                translationX = -minOf(16.dp.toPx(), size.width * .025f) * retreat
                translationY = drag.offsetY(size.height) * depth * .35f
            }.drawWithContent {
                drawContent()
                if (depth > 0f) drawRect(Color.Black, alpha = depth * (.30f - .09f * drag.progress.value))
            }) { content(null) }
        }
        if (shown != null) key(shown) {
            Box(routeLayer(shown == detail).graphicsLayer {
                val held = drag.progress.value * depth
                val shrink = .16f * held
                scaleX = 1f - shrink
                scaleY = scaleX
                val nudge = if (drag.fromLeft) minOf(size.width * .044f, 24.dp.toPx()) else 0f
                translationX = nudge * held + 36.dp.toPx() * (1f - depth)
                translationY = drag.offsetY(size.height) * depth
                alpha = depth
                clip = held > 0f
                if (clip) shape = RoundedCornerShape(36.dp * held)
            }) { content(shown) }
        }
    }
}

// Keep both edges on screen even when the user drags almost vertically.
private fun BackDrag.offsetY(height: Float): Float {
    val limit = height * .04f
    return (travelY * .14f).coerceIn(-limit, limit) * progress.value
}

private fun routeLayer(active: Boolean): Modifier {
    if (active) return Modifier.fillMaxSize()
    return Modifier.fillMaxSize().testTag("background-route").clearAndSetSemantics { }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
}
