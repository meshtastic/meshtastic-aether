package org.meshtastic.aether

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.audio.SinkWatchdog
import org.meshtastic.aether.debug.Diagnostics
import org.meshtastic.aether.light.LightChoice
import org.meshtastic.aether.light.LightTarget
import org.meshtastic.aether.light.lightsSupported
import org.meshtastic.aether.midi.MidiChoice
import org.meshtastic.aether.midi.midiOutputNames
import org.meshtastic.aether.midi.midiSupported
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.theme.AmbientTheme
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.AppCommands
import org.meshtastic.aether.ui.AppearanceState
import org.meshtastic.aether.ui.BrightnessState
import org.meshtastic.aether.ui.ConnectContext
import org.meshtastic.aether.ui.ConnectScreen
import org.meshtastic.aether.ui.DebugContent
import org.meshtastic.aether.ui.DebugPins
import org.meshtastic.aether.ui.HudIcon
import org.meshtastic.aether.ui.HudIcons
import org.meshtastic.aether.ui.LightSettingsState
import org.meshtastic.aether.ui.LinkChoice
import org.meshtastic.aether.ui.MidiSettingsState
import org.meshtastic.aether.ui.MinTouch
import org.meshtastic.aether.ui.PaneInput
import org.meshtastic.aether.ui.PendingConnect
import org.meshtastic.aether.ui.Settings
import org.meshtastic.aether.ui.SettingsContent
import org.meshtastic.aether.ui.SettingsOutputs
import org.meshtastic.aether.ui.SpeakersState
import org.meshtastic.aether.ui.TrackedUpdates
import org.meshtastic.aether.ui.Transport
import org.meshtastic.aether.ui.UpdateChecks
import org.meshtastic.aether.ui.appUpdater
import org.meshtastic.aether.ui.autoConnectLink
import org.meshtastic.aether.ui.resolveBrightness
import org.meshtastic.aether.ui.startFailureText
import org.meshtastic.aether.ui.transport
import org.meshtastic.aether.ui.transportNamed
import org.meshtastic.aether.visual.SceneVisual
import org.meshtastic.aether.visual.SpatialSource

/**
 * How the host launched the app. [link] skips the connect screen; [startupError] is a launch argument the host could
 * not read, shown as a failure on the connect screen. [brightness] is a launch flag's slider level, 0 to 1; with no
 * flag and nothing saved a [launchedFullscreen] start is at the top. [midi] names a MIDI output the music also plays
 * to. [prompt] is a deep link's connection: the connect screen asks before
 * connecting to it. [kiosk] hides Settings and Disconnect, so a public install can't be changed by passers-by.
 */
@Immutable
data class LaunchOptions(
    val link: LinkChoice? = null,
    val startupError: String? = null,
    val brightness: Float? = null,
    val launchedFullscreen: Boolean = false,
    val ask: Boolean = false,
    val midi: String? = null,
    val prompt: LinkChoice? = null,
    /** The `--genre` flag's genre, in place of the saved one for this launch; null plays the saved one. */
    val genre: MusicGenre? = null,
    /** The `--channels` flag's speakers; null plays the ones chosen in Settings. */
    val channels: ChannelLayout? = null,
    /** The `--visual` flag's visual, in place of the saved one for this launch; null draws the saved one. */
    val visual: SceneVisual? = null,
    val kiosk: Boolean = false,
    /** The `--tune` flags' pins, held for every session this launch starts. */
    val tune: ParamPins = ParamPins.NONE,
    /** The `--wled` flag's light controller, in place of the saved one; null keeps the saved one. */
    val wled: LightTarget? = null,
    /** The `--wled-leds` flag's LED count, in place of the saved one. */
    val wledLeds: Int? = null,
)

/**
 * What the host window offers the running session. [onToggleFullscreen] is the host's fullscreen switch, null where the
 * target has none, and [isFullscreen] its state. [hiddenCursor] is a blank pointer icon the app shows after 3 s without
 * pointer movement, null where the host cannot hide the cursor. Then whether a screen reader is on, and the menu
 * commands. [onEnterSpatial] opens the host's headset or AR view of the running session, null where it has none.
 * [sessions] runs the session where it must outlive the window; null runs it with the window. [onAudioStall] is called
 * when a session's audio output stops taking audio ([SinkWatchdog]), null where nothing should watch it.
 */
@Immutable
data class HostWindow(
    val onToggleFullscreen: (() -> Unit)? = null,
    val onEnterSpatial: ((SpatialSource) -> Unit)? = null,
    val isFullscreen: Boolean = false,
    val hiddenCursor: PointerIcon? = null,
    val screenReaderActive: Boolean = false,
    val commands: AppCommands? = null,
    val sessions: SessionHost? = null,
    val onAudioStall: (() -> Unit)? = null,
)

/**
 * The app's saved settings and the platform it runs on, with the [launch] flags that play in place of saved choices
 * for this launch; a test supplies a fake store. [onAudioStall] is called when a session's audio output stalls; null
 * leaves it unwatched.
 */
internal class AppEnvironment(
    val settings: Settings,
    val platform: Platform,
    private val launch: LaunchOptions = LaunchOptions(),
    val onAudioStall: (() -> Unit)? = null,
) {
    /** The `--tune` flags' pins, which every session this launch starts begins with. */
    val tune: ParamPins get() = launch.tune

    /** The speakers a session asks the output for: the `--channels` flag's, else the ones chosen in Settings. */
    fun speakers(): ChannelLayout = launch.channels ?: settings.speakers

    /** The saved MIDI choices, with a `--midi` launch flag naming the output in place of the saved one. */
    fun midiChoice(): MidiChoice = settings.midi.let { saved -> launch.midi?.let { saved.copy(output = it) } ?: saved }

    /** The saved lights, with the `--wled` and `--wled-leds` flags in their place; none where there are no lights. */
    fun lightChoice(): LightChoice = if (!lightsSupported()) LightChoice() else settings.lights.withLaunch(launch)

    /** The genre a session starts on: the `--genre` flag's, else the one last chosen in the HUD. */
    fun startingGenre(): MusicGenre = Genres.starting(launch.genre, settings.genre)

    /** The visual a session draws: the `--visual` flag's, else the one pinned, else the one that matches the genre. */
    fun startingVisual(): SceneVisual = Visuals.starting(launch.visual, settings.visual, startingGenre())
}

/** The app: a tap-to-start screen where the browser needs a gesture, then the connect screen, then the scene. */
@Composable
fun App(launch: LaunchOptions = LaunchOptions(), host: HostWindow = HostWindow()) {
    val platform = remember { getPlatform() }
    val settings = remember { Settings(createKeyValueStore()) }
    AppRoot(settings, platform, launch, host)
}

/** How [platform] drives Settings: tooltips where a keyboard or a remote moves focus onto icons. */
private fun paneInput(platform: Platform) = PaneInput(tooltips = platform.hasKeyboard || platform.isTelevision)

/** The safe drawing area a settings pane keeps inside. */
private val SafeArea: Modifier @Composable get() = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)

/** [App] with its settings and platform supplied, so a test can run it on a fake store. */
@Composable
internal fun AppRoot(
    settings: Settings,
    platform: Platform,
    launch: LaunchOptions = LaunchOptions(),
    host: HostWindow = HostWindow(),
) {
    val settingsState = rememberSettingsState(settings)
    val brightness = remember {
        val level = resolveBrightness(launch.brightness, settings.savedBrightness, launch.launchedFullscreen)
        BrightnessState(level, settings)
    }
    AmbientTheme(brightness.light) {
        val sessions = host.sessions ?: rememberWindowSessions()
        var started by remember { mutableStateOf(!platform.needsTapToStart) }
        val env = remember { AppEnvironment(settings, platform, launch, host.onAudioStall) }
        val opening = rememberOpening(settings, launch, env, sessions, started)
        val app = opening.app
        val backStack = remember {
            // The launch link's session starts from an effect: open on its screen rather than flash the connect screen.
            val first = app.session ?: opening.launched
            mutableStateListOf(
                when {
                    !started -> Screen.TapToStart
                    first != null -> Screen.Playing(first)
                    else -> Screen.Connect
                },
            )
        }
        LaunchedEffect(app.session, started) { if (started) backStack.follow(app.session) }
        IncomingLink(app, started, backStack)
        val engine = sessions.running?.engine
        // The settings entries keep the lambda they were built with, so they read the content through state.
        val content by rememberUpdatedState(
            rememberSettingsContent(settingsState, platform, launch, Screen.SettingsHome in backStack, engine),
        )
        val directive = paneDirective()
        val input = paneInput(platform)
        val safeArea = SafeArea

        AppFrame(sessions.running, backStack, host.screenReaderActive, platform.isTelevision) {
            AppNavDisplay(backStack, directive) {
                entry<Screen.TapToStart> {
                    TapToStart {
                        platform.resumeAudio()
                        backStack.reset(Screen.Connect)
                        started = true
                    }
                }
                entry<Screen.Connect> {
                    ConnectPane(app, settings, platform, connectSettings(app, backStack, launch.kiosk))
                }
                settingsEntries(backStack, { content }, { showsTwoPanes(directive) }, input, safeArea)
                entry<Screen.Playing> { key ->
                    sessions.running?.takeIf { it.session === key.session }?.let { running ->
                        Running(running, env, brightness, host, runningExits(app, backStack, launch.kiosk))
                    }
                }
            }
        }
    }
}

/** What the settings panes edit: the speakers, the MIDI choices and the pane opacity, saved as they change. */
@Stable
private class SettingsState(private val settings: Settings) {
    var paneOpacity by mutableStateOf(settings.paneOpacity)
        private set

    fun choosePaneOpacity(next: Float) {
        paneOpacity = next
        settings.paneOpacity = next
    }

    var midi by mutableStateOf(settings.midi)
        private set

    var speakers by mutableStateOf(settings.speakers)
        private set

    fun chooseSpeakers(next: ChannelLayout) {
        speakers = next
        settings.speakers = next
    }

    fun chooseMidi(next: MidiChoice) {
        midi = next
        settings.midi = next
    }

    var lights by mutableStateOf(settings.lights)
        private set

    fun chooseLights(next: LightChoice) {
        lights = next
        settings.lights = next
    }
}

private fun LightChoice.withLaunch(launch: LaunchOptions): LightChoice =
    copy(target = launch.wled?.toString() ?: target, leds = launch.wledLeds ?: leds)

/** The settings state, with the update checks on the build's own channel. */
@Composable
private fun rememberSettingsState(settings: Settings): SettingsState {
    val state = remember { SettingsState(settings) }
    UpdateChecks(appUpdater)
    return state
}

/**
 * What the settings panes show now; the MIDI outputs are listed each time settings opens, and the running [engine]'s
 * status feeds the Debug Panel.
 */
@Composable
private fun rememberSettingsContent(
    state: SettingsState,
    platform: Platform,
    launch: LaunchOptions,
    open: Boolean,
    engine: AmbientEngine?,
): SettingsContent {
    val updater = appUpdater
    val outputs = remember(open) { if (open && midiSupported()) midiOutputNames() else emptyList() }
    return SettingsContent(
        updates = updater?.let { TrackedUpdates(it, canBrowse = !platform.isTelevision) },
        outputs = SettingsOutputs(
            midi = if (midiSupported()) MidiSettingsState(state.midi, outputs, state::chooseMidi) else null,
            lights = if (lightsSupported()) {
                LightSettingsState(
                    state.lights,
                    state::chooseLights,
                    launch.wled,
                    launch.wledLeds,
                ) { engine?.lightOutput }
            } else {
                null
            },
        ),
        speakers = SpeakersState(state.speakers, engine?.layout, state::chooseSpeakers),
        debug = engine?.let { running ->
            DebugContent({ running.status }, DebugPins({ running.pins }, { running.pins = it }))
        },
        logExport = Diagnostics.logExport,
        appearance = AppearanceState(state.paneOpacity, state::choosePaneOpacity),
    )
}

/** The app's session state and the session the window opens on, from the launch link or the saved one. */
private class Opening(val app: AppSession, val launched: Session?)

/**
 * Starts the launch link, else reconnects to the saved link straight away. A window that comes back to a session
 * [sessions] already runs shows it and starts nothing, though its launch extras arrive again.
 */
@Composable
private fun rememberOpening(
    settings: Settings,
    launch: LaunchOptions,
    env: AppEnvironment,
    sessions: SessionHost,
    started: Boolean,
): Opening {
    val platform = env.platform
    val resumed = remember { sessions.isRunning }
    val launchError = launch.startupError.takeUnless { resumed }
    val initialLink = remember {
        val launchLink = if (launch.ask || resumed) null else launch.link
        // A deep link's question at launch waits for its answer rather than reconnecting underneath it.
        val decided = launchLink != null || launch.prompt != null
        val saved = if (resumed) {
            null
        } else {
            // After Disconnect the saved connection waits on the connect screen instead of reconnecting.
            val reconnectTo = settings.link?.takeIf { settings.reconnects }
            autoConnectLink(reconnectTo, launch.ask, platform.autoConnects, decided, launchError != null)
        }
        launchLink ?: saved
    }
    val startup = remember { initialLink?.let { runCatching { sessionFor(it) } } }
    val opening = remember {
        val failure = launchError ?: startup?.exceptionOrNull()?.let(::startFailureText)
        val pending = launch.prompt?.takeUnless { resumed }?.let(::PendingConnect)
        val app = AppSession(
            settings,
            sessions,
            { createEngine(it, env) },
            failure,
            pending,
        )
        Opening(app, startup?.getOrNull())
    }
    // Started from an effect, not while composing, so an abandoned composition leaves no session running; and only
    // once the app has started, so a browser hears nothing before its tap. A launch flag's link is for this launch
    // only: it never replaces the saved connection.
    LaunchedEffect(started) {
        val launched = opening.launched?.takeIf { started } ?: return@LaunchedEffect
        if (!sessions.isRunning) opening.app.begin(launched)
    }
    return opening
}

/** A session host that lives as long as this window: closing the window ends its session. */
@Composable
private fun rememberWindowSessions(): SessionHost {
    val scope = rememberCoroutineScope()
    return remember { SessionHost(scope) }
}

/** The browser needs a gesture before it plays audio: one tap anywhere starts the app. */
@Composable
private fun TapToStart(onStart: () -> Unit) {
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .clickable(onClickLabel = "Start", role = Role.Button, onClick = onStart)
            .semantics { contentDescription = "Tap to start" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "Tap to start",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Extra inset on a television, where the picture edge can be cropped by overscan. */
private val TV_MARGIN = 48.dp

@Composable
private fun ConnectPane(app: AppSession, settings: Settings, platform: Platform, onSettings: (() -> Unit)?) {
    val tvMargin = if (platform.isTelevision) {
        Modifier.padding(horizontal = TV_MARGIN, vertical = TV_MARGIN / 2)
    } else {
        Modifier
    }
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Column(Modifier.windowInsetsPadding(insets).then(tvMargin).fillMaxSize()) {
        if (onSettings != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                IconButton(onSettings, Modifier.size(MinTouch).semantics { contentDescription = "Settings" }) {
                    HudIcon(HudIcons.Settings)
                }
            }
        }
        ConnectScreen(
            onChoose = app::start,
            context = ConnectContext(
                pending = app.pending,
                failure = app.failure,
                lastNetwork = settings.link?.takeIf { it.transport() == Transport.Network },
                lastMqtt = settings.link as? LinkChoice.Mqtt,
                lastTransport = transportNamed(settings.lastTransport),
            ),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onKind = { settings.lastTransport = it.name },
        )
    }
}
