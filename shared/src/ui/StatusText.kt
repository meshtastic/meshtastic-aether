package org.meshtastic.aether.ui

import org.meshtastic.aether.mesh.ConnectionState

/** The one name for each connection state, shared by the status line and the overlay. */
internal fun linkStatusText(s: ConnectionState): String = when (s) {
    ConnectionState.Connecting -> "Connecting"
    ConnectionState.WarmingUp -> "Listening"
    ConnectionState.Connected -> "Connected"
    ConnectionState.Simulated -> "Demo Mode"
    ConnectionState.Replaying -> "Demo Mode (Replay)"
    ConnectionState.Lost -> "Disconnected"
}

/**
 * The top-of-screen line: the open error when there is one, else the link state while it is not settled; null hides it.
 */
internal fun statusLineText(link: ConnectionState, error: String?): String? = when {
    error != null -> error
    link == ConnectionState.Connecting || link == ConnectionState.WarmingUp -> linkStatusText(link)
    link == ConnectionState.Lost -> "The connection dropped. Retrying."
    else -> null
}

/** What the engine shows while the local network permission is denied. */
internal const val LOCAL_NETWORK_DENIED = "Local network access is off. Allow Nearby devices for Aether in Settings."

/** What the engine shows while a connection keeps failing to open; the raw exception goes to the log only. */
internal fun unreachableText(target: String?): String =
    if (target == null) "Couldn't connect. Retrying." else "Couldn't reach $target. Retrying."

/** Why a session did not start, for the connect screen: our own checks say so, anything else gets a plain line. */
internal fun startFailureText(e: Throwable): String {
    val ownCheck = e is IllegalArgumentException || e is IllegalStateException
    return if (ownCheck) e.message ?: GENERIC_START_FAILURE else GENERIC_START_FAILURE
}

private const val GENERIC_START_FAILURE = "Couldn't connect. Check the node and try again."

/** The first-seconds hint: a pointer, with the key where a keyboard is the usual input, else a tap. */
internal fun controlsHint(hasKeyboard: Boolean, isTelevision: Boolean = false): String = when {
    isTelevision -> "Press Select for controls"
    hasKeyboard -> "Click or press H for controls"
    else -> "Tap for controls"
}

/** How long the status line stays after its text changes, and again at the start of each period. */
internal const val STATUS_SHOW_MILLIS = 10_000L

/** The status line returns for [STATUS_SHOW_MILLIS] each period, counted from the last change. */
internal const val STATUS_PERIOD_MILLIS = 60_000L

private const val STATUS_SHIFT_POSITIONS = 4

/**
 * Whether the status line shows [sinceChangeMillis] after its text last changed: the first 10 s, then 10 s of each
 * minute.
 */
internal fun statusLineVisible(sinceChangeMillis: Long): Boolean =
    sinceChangeMillis >= 0 && sinceChangeMillis % STATUS_PERIOD_MILLIS < STATUS_SHOW_MILLIS

/**
 * Which of four vertical positions the line takes in the period containing [sinceChangeMillis], so it never repeats
 * pixels back to back.
 */
internal fun statusLineShiftSteps(sinceChangeMillis: Long): Int =
    ((sinceChangeMillis.coerceAtLeast(0) / STATUS_PERIOD_MILLIS) % STATUS_SHIFT_POSITIONS).toInt()
