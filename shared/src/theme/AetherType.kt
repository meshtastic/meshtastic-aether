@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.theme

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import org.jetbrains.compose.resources.Font
import org.meshtastic.aether.resources.Res
import org.meshtastic.aether.resources.instrument_sans_medium
import org.meshtastic.aether.resources.instrument_sans_regular
import org.meshtastic.aether.resources.instrument_sans_semibold
import org.meshtastic.aether.resources.instrument_serif_italic
import org.meshtastic.aether.resources.instrument_serif_regular

/**
 * The brand type scale (`docs/brand.md`, Typography): the M3 baseline sizes, line heights and tracking, with the
 * [display] face on the display and headline roles and the [text] face on title, body and label.
 *
 * The serif sits a little tight at large sizes, so display and headline take negative tracking in place of the
 * baseline's.
 *
 * The emphasized styles are the Expressive scale's second voice: the display face's italic for display and headline,
 * and the text face a step heavier for the rest. [display] needs an upright and an italic at normal weight; [text]
 * needs normal, medium and semibold.
 */
fun aetherTypography(display: FontFamily, text: FontFamily): Typography {
    val base = Typography()
    fun TextStyle.voice(tracking: TextUnit, style: FontStyle = FontStyle.Normal) =
        copy(fontFamily = display, fontWeight = FontWeight.Normal, fontStyle = style, letterSpacing = tracking)
    fun TextStyle.voiceEmphasized(tracking: TextUnit) = voice(tracking, FontStyle.Italic)
    fun TextStyle.text(weight: FontWeight) = copy(fontFamily = text, fontWeight = weight, fontStyle = FontStyle.Normal)
    return Typography(
        displayLarge = base.displayLarge.voice(DISPLAY_TRACKING),
        displayMedium = base.displayMedium.voice(DISPLAY_TRACKING),
        displaySmall = base.displaySmall.voice(DISPLAY_TRACKING),
        headlineLarge = base.headlineLarge.voice(HEADLINE_TRACKING),
        headlineMedium = base.headlineMedium.voice(HEADLINE_TRACKING),
        headlineSmall = base.headlineSmall.voice(HEADLINE_TRACKING),
        titleLarge = base.titleLarge.text(FontWeight.Medium),
        titleMedium = base.titleMedium.text(FontWeight.Medium),
        titleSmall = base.titleSmall.text(FontWeight.Medium),
        bodyLarge = base.bodyLarge.text(FontWeight.Normal),
        bodyMedium = base.bodyMedium.text(FontWeight.Normal),
        bodySmall = base.bodySmall.text(FontWeight.Normal),
        labelLarge = base.labelLarge.text(FontWeight.Medium),
        labelMedium = base.labelMedium.text(FontWeight.Medium),
        labelSmall = base.labelSmall.text(FontWeight.Medium),
        displayLargeEmphasized = base.displayLarge.voiceEmphasized(DISPLAY_TRACKING),
        displayMediumEmphasized = base.displayMedium.voiceEmphasized(DISPLAY_TRACKING),
        displaySmallEmphasized = base.displaySmall.voiceEmphasized(DISPLAY_TRACKING),
        headlineLargeEmphasized = base.headlineLarge.voiceEmphasized(HEADLINE_TRACKING),
        headlineMediumEmphasized = base.headlineMedium.voiceEmphasized(HEADLINE_TRACKING),
        headlineSmallEmphasized = base.headlineSmall.voiceEmphasized(HEADLINE_TRACKING),
        titleLargeEmphasized = base.titleLarge.text(FontWeight.SemiBold),
        titleMediumEmphasized = base.titleMedium.text(FontWeight.SemiBold),
        titleSmallEmphasized = base.titleSmall.text(FontWeight.SemiBold),
        bodyLargeEmphasized = base.bodyLarge.text(FontWeight.Medium),
        bodyMediumEmphasized = base.bodyMedium.text(FontWeight.Medium),
        bodySmallEmphasized = base.bodySmall.text(FontWeight.Medium),
        labelLargeEmphasized = base.labelLarge.text(FontWeight.SemiBold),
        labelMediumEmphasized = base.labelMedium.text(FontWeight.SemiBold),
        labelSmallEmphasized = base.labelSmall.text(FontWeight.SemiBold),
    )
}

/** Display tracking, -2% of the size. */
private val DISPLAY_TRACKING = (-0.02).em

/** Headline tracking, -1% of the size. */
private val HEADLINE_TRACKING = (-0.01).em

/** Instrument Serif, the display face: one weight, upright and italic. */
@Composable
private fun instrumentSerif(): FontFamily = FontFamily(
    Font(Res.font.instrument_serif_regular, FontWeight.Normal, FontStyle.Normal),
    Font(Res.font.instrument_serif_italic, FontWeight.Normal, FontStyle.Italic),
)

/** Instrument Sans, the text face, as static instances of its variable font at width 100. */
@Composable
private fun instrumentSans(): FontFamily = FontFamily(
    Font(Res.font.instrument_sans_regular, FontWeight.Normal),
    Font(Res.font.instrument_sans_medium, FontWeight.Medium),
    Font(Res.font.instrument_sans_semibold, FontWeight.SemiBold),
)

/** [aetherTypography] on the bundled faces. */
@Composable
internal fun rememberAetherTypography(): Typography {
    val display = instrumentSerif()
    val text = instrumentSans()
    return remember(display, text) { aetherTypography(display, text) }
}
