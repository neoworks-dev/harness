// The app's Material 3 theme: the device's dynamic colors on Android 12+, a fixed indigo palette
// before, light and dark. The view's tones (accent, muted, success, danger) map onto it here, so
// every renderer draws a tone the same way.
package dev.neoworks.neo.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** What Material's scheme has no slot for: the success tone. */
@Immutable
class NeoColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
)

private val LightNeoColors = NeoColors(
    success = Color(0xFF1B7F3B),
    onSuccess = Color.White,
    successContainer = Color(0xFFB7F2C4),
    onSuccessContainer = Color(0xFF00210B),
)

private val DarkNeoColors = NeoColors(
    success = Color(0xFF7ADB93),
    onSuccess = Color(0xFF00391A),
    successContainer = Color(0xFF0F5228),
    onSuccessContainer = Color(0xFFB7F2C4),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF3B5BDB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE3FF),
    onPrimaryContainer = Color(0xFF001258),
    secondary = Color(0xFF5A5D72),
    tertiary = Color(0xFF9A5B00),
    tertiaryContainer = Color(0xFFFFDDB3),
    onTertiaryContainer = Color(0xFF301A00),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFB9C3FF),
    onPrimary = Color(0xFF0D2486),
    primaryContainer = Color(0xFF2A41B0),
    onPrimaryContainer = Color(0xFFDDE3FF),
    secondary = Color(0xFFC3C5DD),
    tertiary = Color(0xFFFFB95C),
    tertiaryContainer = Color(0xFF734300),
    onTertiaryContainer = Color(0xFFFFDDB3),
)

private val LocalNeoColors = staticCompositionLocalOf { LightNeoColors }

/** The colors beyond Material's scheme. */
object Neo {
    val colors: NeoColors
        @Composable get() = LocalNeoColors.current
}

@Composable
fun NeoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkScheme
        else -> LightScheme
    }
    CompositionLocalProvider(LocalNeoColors provides if (darkTheme) DarkNeoColors else LightNeoColors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** The text color of a tone: accent is the primary color, muted the secondary text, danger the error. Null: no tone. */
@Composable
fun toneColor(tone: String?): Color? = when (tone) {
    "accent" -> MaterialTheme.colorScheme.primary
    "muted" -> MaterialTheme.colorScheme.onSurfaceVariant
    "success" -> Neo.colors.success
    "danger" -> MaterialTheme.colorScheme.error
    else -> null
}

/** The wash behind something of a tone (a tag, a callout). Null: no tone. */
@Composable
fun toneContainer(tone: String?): Color? = when (tone) {
    "accent" -> MaterialTheme.colorScheme.primaryContainer
    "muted" -> MaterialTheme.colorScheme.surfaceContainerHighest
    "success" -> Neo.colors.successContainer
    "danger" -> MaterialTheme.colorScheme.errorContainer
    else -> null
}

/** The text color on [toneContainer]. */
@Composable
fun onToneContainer(tone: String?): Color? = when (tone) {
    "accent" -> MaterialTheme.colorScheme.onPrimaryContainer
    "muted" -> MaterialTheme.colorScheme.onSurfaceVariant
    "success" -> Neo.colors.onSuccessContainer
    "danger" -> MaterialTheme.colorScheme.onErrorContainer
    else -> null
}
