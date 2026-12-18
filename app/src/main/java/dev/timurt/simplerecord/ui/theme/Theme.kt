package dev.timurt.simplerecord.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.CompositionLocalProvider

private val BrandLight = lightColorScheme(
    primary = Color(0xFF2F5BD3),
    secondary = Color(0xFF4F6077),
    tertiary = Color(0xFF00897B),
)

private val BrandDark = darkColorScheme(
    primary = Color(0xFFB3C5FF),
    secondary = Color(0xFFB7C8E1),
    tertiary = Color(0xFF80CBC4),
)

/** Status colours that must not follow the wallpaper: green means ready, red means recording. */
@Immutable
data class StatusColors(
    val ready: Color,
    val onReady: Color,
    val recording: Color,
    val onRecording: Color,
    val warning: Color,
    val onWarning: Color,
)

private val LightStatus = StatusColors(
    ready = Color(0xFFD7F5DD), onReady = Color(0xFF0B3D1A),
    recording = Color(0xFFFFDAD6), onRecording = Color(0xFF5C0A07),
    warning = Color(0xFFFFE8B5), onWarning = Color(0xFF3D2E00),
)

private val DarkStatus = StatusColors(
    ready = Color(0xFF1E4B2B), onReady = Color(0xFFC3F0CD),
    recording = Color(0xFF6B1A14), onRecording = Color(0xFFFFDAD6),
    warning = Color(0xFF5A4300), onWarning = Color(0xFFFFE8B5),
)

val LocalStatusColors = staticCompositionLocalOf { LightStatus }

/** Chart series colours, validated for colour-vision deficiency on light and dark surfaces. */
@Immutable
data class ChartColors(val incoming: Color, val outgoing: Color, val other: Color)

private val LightChart = ChartColors(incoming = Color(0xFF2A78D6), outgoing = Color(0xFFEB6834), other = Color(0xFF898781))
private val DarkChart = ChartColors(incoming = Color(0xFF3987E5), outgoing = Color(0xFFD95926), other = Color(0xFF898781))

val LocalChartColors = staticCompositionLocalOf { LightChart }

/** Neutral tones measured on OxygenOS 16 system Settings; the accent stays the system one. */
@Immutable
data class OsColors(val page: Color, val card: Color, val divider: Color, val chevron: Color, val segmentTrack: Color, val segmentPill: Color)

private val OsLight = OsColors(page = Color(0xFFF0F1F2), card = Color(0xFFFFFFFF), divider = Color(0xFFE0E0E0), chevron = Color(0xFFBDBDBD), segmentTrack = Color(0xFFE4E5E7), segmentPill = Color(0xFFFFFFFF))
private val OsDark = OsColors(page = Color(0xFF000000), card = Color(0xFF1A1A1A), divider = Color(0xFF484848), chevron = Color(0xFF5F5F5F), segmentTrack = Color(0xFF1A1A1A), segmentPill = Color(0xFF3A3A3A))

val LocalOsColors = staticCompositionLocalOf { OsLight }

private val OsShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(14.dp),
)

@Composable
fun SimpleRecordTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val base = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> BrandDark
        else -> BrandLight
    }
    val os = if (dark) OsDark else OsLight
    val colors = base.copy(
        background = os.page,
        surface = os.page,
        surfaceContainer = os.page,
        surfaceContainerLow = os.card,
        surfaceContainerLowest = os.card,
        onSurface = if (dark) Color(0xFFE9E9E9) else Color(0xFF191919),
        onBackground = if (dark) Color(0xFFE9E9E9) else Color(0xFF191919),
        onSurfaceVariant = if (dark) Color(0xFF969696) else Color(0xFF757575),
        outlineVariant = os.divider,
    )
    CompositionLocalProvider(
        LocalStatusColors provides if (dark) DarkStatus else LightStatus,
        LocalChartColors provides if (dark) DarkChart else LightChart,
        LocalOsColors provides os,
    ) {
        MaterialTheme(colorScheme = colors, shapes = OsShapes, content = content)
    }
}
