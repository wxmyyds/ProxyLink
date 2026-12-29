@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.wxmyyds.proxylink

import android.os.Build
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
import androidx.compose.ui.platform.LocalContext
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
    dynamic: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = when {
        dynamic && Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(context)
        dynamic && Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        dark -> darkColorScheme(
            primary = Color(0xFF79DACA), onPrimary = Color(0xFF003730),
            primaryContainer = Color(0xFF005048), onPrimaryContainer = Color(0xFF9AF2E1),
            secondary = Color(0xFFAACDC5), onSecondary = Color(0xFF113731),
            secondaryContainer = Color(0xFF314B48), onSecondaryContainer = Color(0xFFCCE8E3),
            tertiary = Color(0xFFB1C7FF), tertiaryContainer = Color(0xFF253F73),
            onTertiaryContainer = Color(0xFFD9E2FF), surface = Color(0xFF0F1514),
            surfaceContainerLowest = Color(0xFF0A100F), surfaceContainerLow = Color(0xFF171E1C),
            surfaceContainer = Color(0xFF1B2321), surfaceContainerHigh = Color(0xFF252E2C),
            surfaceContainerHighest = Color(0xFF303937), onSurface = Color(0xFFDFE9E5),
            onSurfaceVariant = Color(0xFFBACAC6), outlineVariant = Color(0xFF3D4A47),
        )
        else -> expressiveLightColorScheme().copy(
            primary = Color(0xFF006B5E), onPrimary = Color.White,
            primaryContainer = Color(0xFFA2F2DF), onPrimaryContainer = Color(0xFF004D43),
            secondary = Color(0xFF42655E), onSecondary = Color.White,
            secondaryContainer = Color(0xFFCFEBE4), onSecondaryContainer = Color(0xFF183A34),
            tertiary = Color(0xFF355DAB), tertiaryContainer = Color(0xFFD9E3FF),
            onTertiaryContainer = Color(0xFF153D87), surface = Color(0xFFF5FAF8),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF6F3),
            surfaceContainer = Color(0xFFE7F0ED), surfaceContainerHigh = Color(0xFFDFEAE6),
            surfaceContainerHighest = Color(0xFFD9E4E0), onSurface = Color(0xFF12201D),
            onSurfaceVariant = Color(0xFF465852), outlineVariant = Color(0xFFBFCEC9),
        )
    }
    MaterialExpressiveTheme(colorScheme = colors, content = content)
}
