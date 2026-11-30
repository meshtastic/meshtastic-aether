@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/** Section 8.3's surfaceContainer, interpolated between Neutral 900 and 800: the one scheme color off the scales. */
private val SurfaceContainer = Color(0xFF242533)

/** The design standards' dark scheme role mapping, section 8.3. */
fun ambientColorScheme(): ColorScheme = darkColorScheme(
    primary = Brand.Accent,
    onPrimary = Brand.Neutral950,
    primaryContainer = Brand.Green700,
    onPrimaryContainer = Brand.Green300,
    secondary = Brand.Neutral300,
    onSecondary = Brand.Neutral900,
    secondaryContainer = Brand.Neutral700,
    onSecondaryContainer = Brand.Neutral200,
    tertiary = Brand.Blue300,
    onTertiary = Brand.Blue950,
    tertiaryContainer = Brand.Blue700,
    onTertiaryContainer = Brand.Blue50,
    error = Brand.Error300,
    onError = Brand.Error800,
    errorContainer = Brand.Error700,
    onErrorContainer = Brand.Error100,
    background = Brand.Neutral900,
    onBackground = Brand.Neutral100,
    surface = Brand.Neutral900,
    onSurface = Brand.Neutral100,
    surfaceVariant = Brand.NeutralVariant700,
    onSurfaceVariant = Brand.NeutralVariant300,
    outline = Brand.NeutralVariant500,
    outlineVariant = Brand.NeutralVariant700,
    inverseSurface = Brand.Neutral100,
    inverseOnSurface = Brand.Neutral800,
    inversePrimary = Brand.Green700,
    surfaceTint = Brand.Accent,
    scrim = Color.Black,
    surfaceDim = Brand.Neutral950,
    surfaceBright = Brand.Neutral700,
    surfaceContainerLowest = Brand.Neutral950,
    surfaceContainerLow = Brand.Neutral900,
    surfaceContainer = SurfaceContainer,
    surfaceContainerHigh = Brand.Neutral800,
    surfaceContainerHighest = Brand.Neutral700,
)

val LocalSceneLight = compositionLocalOf { Brightness.light(Brightness.DEFAULT) }

/**
 * Expressive Material theme with the standards' dark scheme, the brand type scale, the stock shape scale, the calm
 * standard motion scheme, and the scene [light] the brightness slider sets. `docs/brand.md` is the spec each
 * slot follows.
 */
@Composable
fun AmbientTheme(light: SceneLight = Brightness.light(Brightness.DEFAULT), content: @Composable () -> Unit) {
    val scheme = remember { ambientColorScheme() }
    CompositionLocalProvider(LocalSceneLight provides light) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.standard(),
            typography = rememberAetherTypography(),
        ) {
            // Plain Text outside a Surface would take the default content color, black, and vanish on the dark field.
            CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
        }
    }
}
