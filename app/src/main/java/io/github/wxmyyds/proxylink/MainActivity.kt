@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.remember
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val model: DashboardModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            ProxyLinkTheme {
                val state by model.state.collectAsStateWithLifecycle()
                DashboardScreen(state, model)
            }
        }
    }
}

@Composable
internal fun ProxyLinkTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = remember(dark) { proxyLinkColors(dark) }
    MaterialExpressiveTheme(colorScheme = colors, content = content)
}

internal fun proxyLinkColors(dark: Boolean): ColorScheme {
    // ColdFront's default palette and surface layering, independent of wallpaper.
    val palette = dynamicColorScheme(seedColor = Color(0xFF595A9E), isDark = dark,
        style = PaletteStyle.TonalSpot, contrastLevel = 0.0, specVersion = ColorSpec.SpecVersion.SPEC_2025)
    return palette.copy(background = palette.surfaceContainer, onBackground = palette.onSurface)
}
