// The app's look is the neoworks design system (neoworks.dev/packages/ui-compose): its NeoTheme
// gives the colors, Geist and the components. The renderer and the few Material widgets kept
// (sheets, pull to refresh, text selection) read MaterialTheme, so its scheme and type scale are
// derived here from the same tokens: every surface, accent and text size comes from one place.
package dev.neoworks.neo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.tokens.NeoColors

@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    NeoTheme(darkTheme = darkTheme) {
        val colors = NeoTheme.colors
        val fonts = NeoTheme.fontFamilies
        MaterialTheme(
            colorScheme = materialScheme(colors, darkTheme),
            typography = materialTypography(fonts.sans),
            shapes = Shapes(
                extraSmall = RoundedCornerShape(6.dp),
                small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(14.dp),
                large = RoundedCornerShape(20.dp),
                extraLarge = RoundedCornerShape(28.dp),
            ),
        ) {
            // Material's text takes LocalContentColor, black unless a Surface sets it; the screens
            // draw on the design system's own backgrounds, so the root sets it to the text color.
            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides colors.text, content = content)
        }
    }
}

private fun materialScheme(c: NeoColors, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        // Primary actions in ink, near-white on dark and near-black on light, like otter and drift;
        // links take tertiary, the info blue.
        primary = c.fill,
        onPrimary = c.onFill,
        primaryContainer = c.successSoft,
        onPrimaryContainer = c.text,
        secondary = c.muted,
        onSecondary = c.surface,
        secondaryContainer = c.sunken,
        onSecondaryContainer = c.text,
        tertiary = c.info,
        tertiaryContainer = c.infoSoft,
        onTertiaryContainer = c.text,
        background = c.canvas,
        onBackground = c.text,
        surface = c.canvas,
        onSurface = c.text,
        surfaceVariant = c.sunken,
        onSurfaceVariant = c.muted,
        surfaceContainerLowest = c.surface,
        surfaceContainerLow = c.surface,
        surfaceContainer = c.surface,
        surfaceContainerHigh = c.sunken,
        surfaceContainerHighest = c.hover,
        surfaceTint = Color.Transparent,
        outline = c.lineStrong,
        outlineVariant = c.line,
        error = c.danger,
        onError = c.surface,
        errorContainer = c.dangerSoft,
        onErrorContainer = c.text,
        inverseSurface = c.fill,
        inverseOnSurface = c.onFill,
        scrim = Color.Black.copy(alpha = 0.4f),
    )
}

/** Material's roles on Geist, sized for a phone; headings bold, as otter's and drift's are. */
private fun materialTypography(sans: FontFamily): Typography {
    fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
        TextStyle(fontFamily = sans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)
    return Typography(
        displaySmall = style(36, 42, FontWeight.Bold, -1.2),
        headlineLarge = style(32, 38, FontWeight.Bold, -1.0),
        headlineMedium = style(28, 34, FontWeight.Bold, -0.8),
        headlineSmall = style(24, 30, FontWeight.Bold, -0.6),
        titleLarge = style(23, 30, FontWeight.Bold, -0.4),
        titleMedium = style(19, 26, FontWeight.SemiBold, -0.2),
        titleSmall = style(17, 24, FontWeight.Medium),
        // bodyMedium is the chat's prose: sized like Claude's app, the measure a phone reads well.
        bodyLarge = style(19, 28),
        bodyMedium = style(17, 26),
        bodySmall = style(15, 21),
        labelLarge = style(15, 21, FontWeight.Medium),
        labelMedium = style(14, 19, FontWeight.Medium),
        labelSmall = style(12, 16, FontWeight.Medium),
    )
}

/** What Material's scheme has no slot for. */
@Immutable
class StatusColors(val success: Color, val successSoft: Color, val warning: Color, val warningSoft: Color)

object Neo {
    val colors: StatusColors
        @Composable
        @ReadOnlyComposable
        get() = NeoTheme.colors.let { StatusColors(it.success, it.successSoft, it.warning, it.warningSoft) }
}

/** The text color of a tone: accent, muted, success, danger. Null: no tone. */
@Composable
fun toneColor(tone: String?): Color? = when (tone) {
    "accent" -> NeoTheme.colors.accent
    "muted" -> NeoTheme.colors.muted
    "success" -> NeoTheme.colors.success
    "danger" -> NeoTheme.colors.danger
    else -> null
}

/** The wash behind something of a tone (a tag, a callout). Null: no tone. */
@Composable
fun toneContainer(tone: String?): Color? = when (tone) {
    "accent" -> NeoTheme.colors.infoSoft
    "muted" -> NeoTheme.colors.sunken
    "success" -> NeoTheme.colors.successSoft
    "danger" -> NeoTheme.colors.dangerSoft
    else -> null
}

/** The text color on [toneContainer]. */
@Composable
fun onToneContainer(tone: String?): Color? = when (tone) {
    "accent", "success", "danger" -> NeoTheme.colors.text
    "muted" -> NeoTheme.colors.muted
    else -> null
}
