package org.meshtastic.aether.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import org.meshtastic.aether.Genres
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.visual.SceneVisual

/** What a key press asks for; [keyActionFor] is the one table that maps keys to these. */
internal enum class KeyAction(
    /** True when holding the key should repeat the action. */
    val repeats: Boolean = false,
) {
    ToggleOverlay,
    ToggleFullscreen,
    Escape,
    VolumeUp(repeats = true),
    VolumeDown(repeats = true),
    ToggleMute,
    Disconnect,
    ToggleHeadphones,
    ChooseGenre,
    ChooseVisual,
}

/**
 * H overlay, F fullscreen, Esc close or leave fullscreen, Up and Down volume, M mute, P headphones, D disconnect, G
 * the genre list, V the visual list; null for any other key.
 * A TV remote has no letters: Select (D-pad center) opens the HUD and Play/Pause mutes. A focused HUD button
 * consumes Select first, so the HUD's own buttons still work.
 */
internal fun keyActionFor(key: Key): KeyAction? = when (key) {
    Key.H, Key.DirectionCenter -> KeyAction.ToggleOverlay
    Key.F -> KeyAction.ToggleFullscreen
    Key.Escape -> KeyAction.Escape
    Key.DirectionUp -> KeyAction.VolumeUp
    Key.DirectionDown -> KeyAction.VolumeDown
    Key.M, Key.MediaPlayPause -> KeyAction.ToggleMute
    Key.D -> KeyAction.Disconnect
    Key.P -> KeyAction.ToggleHeadphones
    Key.G -> KeyAction.ChooseGenre
    Key.V -> KeyAction.ChooseVisual
    else -> null
}

/** Something the host or the app must do after a key; [Controls] only changes its own state. */
internal enum class Effect { None, ToggleFullscreen, Disconnect }

/** How long the second Disconnect press may follow the first. */
internal const val DISCONNECT_CONFIRM_MILLIS = 3_000L

/**
 * The two-press guard on Disconnect, shared by the button and the D key: the first press arms it and shows a hint, a
 * second within [DISCONNECT_CONFIRM_MILLIS] confirms. Time is passed in, so it tests without a clock.
 */
internal class DisconnectConfirm {
    private var armedAt by mutableLongStateOf(NOT_ARMED)

    /** True from the first press until it is confirmed or expires; drives the hint. */
    val armed: Boolean get() = armedAt != NOT_ARMED

    /** Whether the system Back made the latest arming press, so the hint names Back and a second Back confirms. */
    var byBack by mutableStateOf(false)

    /**
     * A press at [nowMillis]: true when it confirms an armed press, false when it only arms (or re-arms after expiry).
     */
    fun press(nowMillis: Long): Boolean {
        val first = armedAt
        if (first != NOT_ARMED && nowMillis - first in 0 until DISCONNECT_CONFIRM_MILLIS) {
            clear()
            return true
        }
        armedAt = nowMillis
        byBack = false
        return false
    }

    /** Drops the armed state, after the window passed or the HUD went away. */
    fun clear() {
        armedAt = NOT_ARMED
    }

    private companion object {
        const val NOT_ARMED = Long.MIN_VALUE
    }
}

/**
 * The viewer's controls: overlay, volume, mute, headphones, genre and visual. Plain state, so a key table can be tested
 * without a window. [genres] and [visuals] are what the two lists offer; with fewer than two there is no list.
 */
@Suppress("LongParameterList")
internal class Controls(
    volume: Float = 1f,
    headphones: Boolean = false,
    genre: MusicGenre = Genres.default,
    val genres: List<MusicGenre> = emptyList(),
    pinnedVisual: SceneVisual? = null,
    val visuals: List<SceneVisual> = emptyList(),
    /** The genre and visual picked; a running session's own, so the system media controls change them too. */
    val picks: Picks = Picks(genre, pinnedVisual),
) {
    /** Whether the sound is placed for headphones; the engine and the saved setting follow it. */
    var headphones by mutableStateOf(headphones)

    /** The genre chosen; the engine fades to it and the saved setting follows. */
    var genre: MusicGenre by picks::genre

    /** Whether there is a choice of genre to offer. */
    val choosesGenre: Boolean get() = genres.size > 1

    /** Whether the genre list is open over its HUD button. */
    var genreListOpen by mutableStateOf(false)

    /** The visual the viewer picked by hand, which stays until changed; null is Match genre. Saved as it changes. */
    var pinnedVisual: SceneVisual? by picks::pinnedVisual

    /** The visual drawn: the pinned one, else the one that matches the [genre]; the engine hands the scene to it. */
    val visual: SceneVisual get() = picks.visual

    /** Whether there is a choice of visual to offer. */
    val choosesVisual: Boolean get() = visuals.size > 1

    /** Whether the visual list is open over its HUD button. */
    var visualListOpen by mutableStateOf(false)

    var overlayOpen by mutableStateOf(false)

    /**
     * Whether the HUD puts focus on its first control when it opens, so the D-pad, arrows, Tab and a screen reader
     * start there. A tap or click opens it without: Material shows a focused control's tooltip until focus leaves,
     * and a focused HUD never hides on its own.
     */
    var focusOnOpen by mutableStateOf(true)

    val disconnect = DisconnectConfirm()

    /** Keyboard or screen-reader focus is inside the HUD; the auto-hide timer waits. */
    var focusWithin by mutableStateOf(false)

    /** A pointer is down on a HUD control; the auto-hide timer waits. */
    var pressed by mutableStateOf(false)

    /** How many HUD popouts (the volume and brightness sliders) are open; the auto-hide timer waits while any is. */
    var popouts by mutableIntStateOf(0)

    val popoutOpen: Boolean get() = popouts > 0

    /** Whether the viewer is using a HUD control right now. */
    val held: Boolean get() = focusWithin || pressed || popoutOpen

    /** Volume 0..1 before muting. */
    var volume by mutableFloatStateOf(volume.coerceIn(0f, 1f))

    var muted by mutableStateOf(false)

    /** What the engine plays: silent while muted. */
    val effectiveVolume: Float get() = if (muted) 0f else volume

    /**
     * Applies [action]. [fullscreen] is whether the host is fullscreen now and [canFullscreen] whether it has a switch;
     * the result says what the caller must do and, through [consumed], whether the key was used. [now] times the
     * Disconnect confirmation; its first press opens the overlay so the hint is on screen.
     */
    fun apply(action: KeyAction, fullscreen: Boolean, canFullscreen: Boolean, now: Long = nowMillis()): Result =
        when (action) {
            KeyAction.ToggleOverlay -> {
                focusOnOpen = true
                overlayOpen = !overlayOpen
                Result(true, Effect.None)
            }
            KeyAction.ToggleFullscreen -> fullscreenSwitch(canFullscreen)
            KeyAction.Escape -> escape(fullscreen, canFullscreen)
            KeyAction.VolumeUp -> step(VOLUME_STEP)
            KeyAction.VolumeDown -> step(-VOLUME_STEP)
            KeyAction.ToggleMute -> {
                muted = !muted
                Result(true, Effect.None)
            }
            KeyAction.ToggleHeadphones -> {
                headphones = !headphones
                Result(true, Effect.None)
            }
            KeyAction.Disconnect -> disconnectPress(now)
            KeyAction.ChooseGenre -> chooseGenre()
            KeyAction.ChooseVisual -> chooseVisual()
        }

    /** G opens the HUD with the genre list over its button; unused when there is no choice to offer. */
    private fun chooseGenre(): Result {
        if (!choosesGenre) return Result(false, Effect.None)
        focusOnOpen = true
        overlayOpen = true
        visualListOpen = false
        genreListOpen = true
        return Result(true, Effect.None)
    }

    /** V opens the HUD with the visual list over its button; unused when there is no choice to offer. */
    private fun chooseVisual(): Result {
        if (!choosesVisual) return Result(false, Effect.None)
        focusOnOpen = true
        overlayOpen = true
        genreListOpen = false
        visualListOpen = true
        return Result(true, Effect.None)
    }

    private fun fullscreenSwitch(canFullscreen: Boolean): Result =
        if (canFullscreen) Result(true, Effect.ToggleFullscreen) else Result(false, Effect.None)

    /** Esc closes the HUD first, then leaves fullscreen; otherwise it is not used. */
    private fun escape(fullscreen: Boolean, canFullscreen: Boolean): Result = when {
        overlayOpen -> {
            overlayOpen = false
            Result(true, Effect.None)
        }
        fullscreen && canFullscreen -> Result(true, Effect.ToggleFullscreen)
        else -> Result(false, Effect.None)
    }

    /** A confirming press disconnects; an arming one opens the HUD so the hint is on screen. */
    private fun disconnectPress(now: Long): Result = if (disconnect.press(now)) {
        Result(true, Effect.Disconnect)
    } else {
        focusOnOpen = true
        overlayOpen = true
        Result(true, Effect.None)
    }

    /** A tap or click on the scene shows or hides the HUD, leaving focus where it is. */
    fun togglePointer() {
        focusOnOpen = false
        overlayOpen = !overlayOpen
    }

    /**
     * The Back key while the scene is up: closes the HUD and says so, or returns false when there is nothing to close
     * and the system's own Back (leave the session) applies. A focused HUD control would otherwise spend the first
     * Back on its focus.
     */
    fun back(): Boolean {
        if (!overlayOpen) return false
        overlayOpen = false
        return true
    }

    private var backHeld = false

    /**
     * The Back key as the scene sees it before the system does, true when used here: a press while the HUD is open
     * [back]s on its release. A press that would confirm a Back-armed disconnect, and the release of a press the system
     * took, go on to [systemBack]; on a TV that release arrives after the system's Back has already opened the HUD.
     */
    fun backKey(down: Boolean): Boolean {
        if (down) {
            backHeld = overlayOpen && !(disconnect.armed && disconnect.byBack)
            return backHeld
        }
        val held = backHeld
        backHeld = false
        return held && back()
    }

    /**
     * The system Back on the scene, true when it should leave the session. Where [confirmLeave] (a TV, where one stray
     * press would end the music) a Back with the HUD closed arms the Disconnect confirmation and opens the HUD on its
     * hint, and a second Back within [DISCONNECT_CONFIRM_MILLIS] leaves; elsewhere it closes the HUD, then leaves.
     */
    fun systemBack(confirmLeave: Boolean, now: Long = nowMillis()): Boolean {
        val armedByBack = confirmLeave && disconnect.armed && disconnect.byBack
        return when {
            !armedByBack && overlayOpen -> {
                overlayOpen = false
                false
            }
            confirmLeave -> backPress(armedByBack, now)
            else -> true
        }
    }

    /** A Back that confirms an armed Back or arms afresh: a press of the Disconnect button is not half of it. */
    private fun backPress(armedByBack: Boolean, now: Long): Boolean {
        if (!armedByBack) disconnect.clear()
        if (disconnectPress(now).effect == Effect.Disconnect) return true
        disconnect.byBack = true
        // A focused HUD button's tooltip would cover the hint, and focus would keep the HUD from hiding on its own.
        focusOnOpen = false
        return false
    }

    private fun step(delta: Float): Result {
        volume = (volume + delta).coerceIn(0f, 1f)
        muted = false
        return Result(true, Effect.None)
    }

    class Result(val consumed: Boolean, val effect: Effect)

    companion object {
        const val VOLUME_STEP = 0.05f
    }
}

/** How long the master volume takes to rise from silence at the start of each session. */
internal const val FADE_IN_MILLIS = 3_000L

/** The master fade-in multiplier 0..1 [elapsedMillis] after the session started: a straight ramp from silence. */
internal fun fadeIn(elapsedMillis: Long, rampMillis: Long = FADE_IN_MILLIS): Float =
    (elapsedMillis.toDouble() / rampMillis).coerceIn(0.0, 1.0).toFloat()

private const val OVERLAY_IDLE_MILLIS = 15_000L

/** Whether the overlay should close: no input for 15 s, and never while a control is [held] (focused or pressed). */
internal fun overlayExpired(idleMillis: Long, held: Boolean = false): Boolean =
    !held && idleMillis >= OVERLAY_IDLE_MILLIS

/**
 * The gain for a slider [position] from 0 to 1: a cubic audio taper, so equal steps of the slider sound like equal
 * steps of loudness (about 60 dB from a step above silence to full) where a linear gain crowds every audible change
 * into the bottom of the travel.
 */
internal fun audioTaper(position: Float): Float {
    val p = position.coerceIn(0f, 1f)
    return p * p * p
}
