package org.meshtastic.aether.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.preloadFont
import org.meshtastic.aether.resources.Res
import org.meshtastic.aether.resources.instrument_sans_medium
import org.meshtastic.aether.resources.instrument_sans_regular
import org.meshtastic.aether.resources.instrument_sans_semibold
import org.meshtastic.aether.resources.instrument_serif_italic
import org.meshtastic.aether.resources.instrument_serif_regular

/** How long the first frame waits for the faces; a failed load never completes, and the page then uses the fallback. */
private const val FONT_WAIT_MS = 3_000L

/**
 * True once the bundled faces of [rememberAetherTypography] are decoded, so the first frame draws in them rather
 * than in the browser's fallback face, or once [FONT_WAIT_MS] has passed. The weights and styles match that
 * function's, which keys the font cache.
 */
@Composable
fun aetherFontsReady(): Boolean {
    val gaveUp = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(FONT_WAIT_MS)
        gaveUp.value = true
    }
    val faces = listOf(
        preloadFont(Res.font.instrument_serif_regular, FontWeight.Normal, FontStyle.Normal),
        preloadFont(Res.font.instrument_serif_italic, FontWeight.Normal, FontStyle.Italic),
        preloadFont(Res.font.instrument_sans_regular, FontWeight.Normal),
        preloadFont(Res.font.instrument_sans_medium, FontWeight.Medium),
        preloadFont(Res.font.instrument_sans_semibold, FontWeight.SemiBold),
    )
    return gaveUp.value || faces.all { it.value != null }
}
