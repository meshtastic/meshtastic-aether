package org.meshtastic.aether

/*
 * A kiosk (`--kiosk`) is a public install that passers-by must not change: no way into Settings and no Disconnect.
 */

/** The connect screen's way into Settings, which cancels a pending deep link's question; none in a kiosk. */
internal fun connectSettings(app: AppSession, backStack: MutableList<Screen>, kiosk: Boolean): (() -> Unit)? =
    if (kiosk) {
        null
    } else {
        {
            app.pending?.cancel()
            backStack.add(Screen.SettingsHome)
        }
    }

/** Where the running scene can go: back to the connect screen or into Settings, or nowhere in a kiosk. */
internal fun runningExits(app: AppSession, backStack: MutableList<Screen>, kiosk: Boolean): RunningExits =
    if (kiosk) RunningExits(stop = null) else RunningExits(app::disconnect) { backStack.add(Screen.SettingsHome) }
