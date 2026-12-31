package io.github.wxmyyds.proxylink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay

// A null detail is the entire tab layout, including the bottom bar or navigation rail.
private data class Screen(val detail: SettingsDetail? = null)

@Composable
internal fun SettingsNavigation(
    detail: SettingsDetail?, predictive: Boolean, onBack: () -> Unit,
    content: @Composable (SettingsDetail?) -> Unit,
) {
    // Derive the stack from the selected detail. Never keep a second mutable route history.
    val stack = remember(detail) {
        if (detail == null) listOf(Screen()) else listOf(Screen(), Screen(detail))
    }
    // Navigation 3 retains entries by key. Keep their content and back policy up to date.
    val render by rememberUpdatedState(content)
    val selected by rememberUpdatedState(detail)
    val useGesture by rememberUpdatedState(supportsPredictiveBack && predictive)
    val close by rememberUpdatedState(onBack)

    // Leave predictivePopTransitionSpec to AndroidX, including gesture seeking and cancellation.
    NavDisplay(backStack = stack, onBack = onBack, modifier = Modifier.fillMaxSize()) { screen ->
        NavEntry(screen) { route ->
            val active = route.detail == selected
            // When disabled, consume only a completed back. A dirty form still takes precedence.
            BackHandler(active && route.detail != null && !useGesture) { close() }
            val layer = if (active) Modifier else Modifier.testTag("background-route")
                .clearAndSetSemantics { }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            Box(layer.fillMaxSize()) { render(route.detail) }
        }
    }
}
