@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import android.graphics.Color.TRANSPARENT
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec

class MainActivity : ComponentActivity() {
    private val model: DashboardModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            ProxyLinkTheme(state.appearance) { dark ->
                LaunchedEffect(dark) {
                    val bars = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT) { dark }
                    enableEdgeToEdge(bars, bars)
                }
                DashboardScreen(state, model)
            }
        }
    }
}

@Composable
internal fun ProxyLinkTheme(appearance: Appearance, content: @Composable (Boolean) -> Unit) {
    val dark = appearance.mode.isDark(isSystemInDarkTheme())
    val seed = appearance.colorSeed()
    val colors = remember(dark, seed, appearance.palette) { proxyLinkColors(dark, appearance.palette, seed) }
    MaterialExpressiveTheme(colorScheme = colors) { content(dark) }
}

private val BrandSeed = Color(0xFF595A9E)

@Composable
internal fun Appearance.colorSeed(): Color = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    colorResource(android.R.color.system_accent1_500)
} else BrandSeed

internal fun proxyLinkColors(dark: Boolean, style: PaletteStyle = PaletteStyle.TonalSpot,
                             seed: Color = BrandSeed): ColorScheme {
    // Like ColdFront, use the 2025 spec only for the four variants it defines.
    val spec = when (style) {
        PaletteStyle.TonalSpot, PaletteStyle.Neutral, PaletteStyle.Vibrant, PaletteStyle.Expressive ->
            ColorSpec.SpecVersion.SPEC_2025
        else -> ColorSpec.SpecVersion.SPEC_2021
    }
    val colors = dynamicColorScheme(seedColor = seed, isDark = dark, style = style,
        contrastLevel = 0.0, specVersion = spec)
    return colors.copy(background = colors.surfaceContainer, onBackground = colors.onSurface)
}
