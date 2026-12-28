/*
 * Colours and type. Dark theme is the default because the app is mostly used in a car at night;
 * dashboard mode always uses pure black so OLED screens switch pixels off. GaugeColors
 * (LocalGauge) holds the semantic colours gauges use: accent, good, warn, alarm, track and text.
 */
package dev.redline.obd.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.redline.obd.core.data.ThemeMode

/**
 * The colours gauges and charts are drawn with. Read them from [LocalGauge]. [graph] is one colour per
 * line on a chart.
 */
@Immutable
data class GaugeColors(
    val track: Color,
    val tick: Color,
    val accent: Color,
    val warn: Color,
    val alarm: Color,
    val good: Color,
    val text: Color,
    val muted: Color,
    val tile: Color,
    val tileBorder: Color,
    val graph: List<Color>,
)

private val DarkGauge = GaugeColors(
    track = Color(0xFF252A33), tick = Color(0xFF3A414D), accent = Color(0xFF5AC8FA),
    warn = Color(0xFFFFB020), alarm = Color(0xFFFF453A), good = Color(0xFF34C759),
    text = Color(0xFFECEEF1), muted = Color(0xFF8A93A3), tile = Color(0xFF12151A), tileBorder = Color(0xFF1E232B),
    graph = listOf(Color(0xFF5AC8FA), Color(0xFFFFB020), Color(0xFFBF5AF2), Color(0xFF34C759), Color(0xFFFF6B6B), Color(0xFFE5E5EA)),
)

private val LightGauge = GaugeColors(
    track = Color(0xFFE3E6EB), tick = Color(0xFFC5CAD3), accent = Color(0xFF0A84FF),
    warn = Color(0xFFE08A00), alarm = Color(0xFFE5342B), good = Color(0xFF248A3D),
    text = Color(0xFF111418), muted = Color(0xFF5E6673), tile = Color(0xFFFFFFFF), tileBorder = Color(0xFFE6E9EE),
    graph = listOf(Color(0xFF0A84FF), Color(0xFFE08A00), Color(0xFF8944AB), Color(0xFF248A3D), Color(0xFFD70015), Color(0xFF3A3A3C)),
)

/** Dashboard mode is always pure black for OLED panels at night. */
val DashGauge = DarkGauge.copy(tile = Color(0xFF000000), tileBorder = Color(0xFF15181D))

/** The gauge colours for the current theme. Dashboard mode swaps in [DashGauge]. */
val LocalGauge = staticCompositionLocalOf { DarkGauge }

private val darkScheme = darkColorScheme(
    primary = Color(0xFF5AC8FA), onPrimary = Color(0xFF00131C),
    primaryContainer = Color(0xFF103446), onPrimaryContainer = Color(0xFFCDEBFA),
    secondary = Color(0xFF9AA4B5), onSecondary = Color(0xFF0B0D10),
    secondaryContainer = Color(0xFF1F242C), onSecondaryContainer = Color(0xFFE2E6EC),
    tertiary = Color(0xFFFFB020),
    background = Color(0xFF0B0D10), onBackground = Color(0xFFECEEF1),
    surface = Color(0xFF0B0D10), onSurface = Color(0xFFECEEF1),
    surfaceVariant = Color(0xFF181C22), onSurfaceVariant = Color(0xFF9AA2B0),
    surfaceContainerLowest = Color(0xFF07080A), surfaceContainerLow = Color(0xFF101318),
    surfaceContainer = Color(0xFF13161B), surfaceContainerHigh = Color(0xFF191D23), surfaceContainerHighest = Color(0xFF20252C),
    outline = Color(0xFF2E343E), outlineVariant = Color(0xFF1E232B),
    error = Color(0xFFFF6B60), onError = Color(0xFF1A0000),
)

private val lightScheme = lightColorScheme(
    primary = Color(0xFF0A84FF), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8EAFF), onPrimaryContainer = Color(0xFF00274D),
    secondary = Color(0xFF5E6673), secondaryContainer = Color(0xFFE9ECF0), onSecondaryContainer = Color(0xFF1B1F24),
    tertiary = Color(0xFFE08A00),
    background = Color(0xFFF5F6F8), onBackground = Color(0xFF111418),
    surface = Color(0xFFF5F6F8), onSurface = Color(0xFF111418),
    surfaceVariant = Color(0xFFEDEFF2), onSurfaceVariant = Color(0xFF5E6673),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFBFC),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF0F2F5), surfaceContainerHighest = Color(0xFFE8EBEF),
    outline = Color(0xFFD3D8DF), outlineVariant = Color(0xFFE6E9EE),
)

private val base = Typography()
private val typography = Typography(
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = base.labelSmall.copy(letterSpacing = 0.6.sp),
)

/** Tabular figures so numbers don't jitter as they change. */
val Numeric = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp)

/** Wraps the whole app in its colours and type. */
@Composable
fun RedlineTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    CompositionLocalProvider(LocalGauge provides if (dark) DarkGauge else LightGauge) {
        MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, typography = typography) {
            Surface(color = MaterialTheme.colorScheme.background, content = content)
        }
    }
}
