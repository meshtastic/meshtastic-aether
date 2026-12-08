@file:OptIn(ExperimentalWasmJsInterop::class)

package org.meshtastic.aether

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeViewport
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.debug.Diagnostics
import org.meshtastic.aether.theme.aetherFontsReady
import org.meshtastic.aether.ui.DEEP_LINK_HOST
import org.meshtastic.aether.ui.DEEP_LINK_SCHEME
import org.meshtastic.aether.ui.launchPrompt
import org.meshtastic.aether.ui.parseDeepLink
import org.meshtastic.aether.ui.parseLaunchArgs
import org.meshtastic.aether.visual.ReducedMotion
import kotlin.js.ExperimentalWasmJsInterop

@JsFun(
    """() => {
  const p = document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen();
  if (p && p.catch) p.catch(() => {});
}""",
)
private external fun toggleBrowserFullscreen()

@JsFun(
    """() => {
  let lock = null;
  const request = async () => {
    if (lock && !lock.released) return;
    if (!navigator.wakeLock) { console.warn('keepawake: the browser has no wake lock; the screen may blank'); return; }
    try {
      lock = await navigator.wakeLock.request('screen');
      console.info('keepawake: wake lock held');
    } catch (e) {
      console.warn('keepawake: wake lock refused: ' + e);
    }
  };
  request();
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') request(); });
}""",
)
private external fun keepAwake()

/** Calls [onChange] with the browser's `prefers-reduced-motion` now and on each change. */
@JsFun(
    """(onChange) => {
  if (!window.matchMedia) return;
  const query = window.matchMedia('(prefers-reduced-motion: reduce)');
  onChange(query.matches);
  query.addEventListener('change', (e) => onChange(e.matches));
}""",
)
private external fun watchReducedMotion(onChange: (Boolean) -> Unit)

@JsFun("() => window.location.pathname + window.location.search")
private external fun pagePath(): String

/** The page's `?channels=5.1` (or `7.1`, `2.0`), the web's form of `--channels`; empty when absent. */
@JsFun("() => new URLSearchParams(window.location.search).get('channels') || ''")
private external fun pageChannels(): String

/** Drops the deep link's path and query, so a reload or a saved bookmark does not ask again. */
@JsFun("() => window.history.replaceState(null, '', '/')")
private external fun clearPageLink()

/**
 * A deep link the page was opened at (`/connections?address=...`), read as the custom scheme's link on any host, so a
 * local or preview server behaves like aether.meshtastic.org.
 */
private fun pageLaunch(): LaunchOptions {
    val channels = ChannelLayout.parse(pageChannels())
    val url = "$DEEP_LINK_SCHEME://$DEEP_LINK_HOST${pagePath()}"
    if (parseDeepLink(url) == null) return LaunchOptions(channels = channels)
    clearPageLink()
    val args = arrayOf(url)
    val launch = parseLaunchArgs(args)
    return LaunchOptions(ask = launch.ask, prompt = launchPrompt(args), channels = channels)
}

fun main() {
    Diagnostics.install()
    keepAwake()
    watchReducedMotion { ReducedMotion.enabled = it }
    val launch = pageLaunch()
    var spatialMode by mutableIntStateOf(SPATIAL_NONE)
    probeSpatial { spatialMode = it }
    ComposeViewport {
        val mode = spatialMode
        if (aetherFontsReady()) {
            App(
                launch = launch,
                host = HostWindow(
                    onToggleFullscreen = ::toggleBrowserFullscreen,
                    onEnterSpatial = if (mode == SPATIAL_NONE) null else { source -> enterSpatial(mode, source) },
                ),
            )
        }
    }
}
