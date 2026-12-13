package org.meshtastic.aether

import android.animation.ValueAnimator
import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.aether.ble.AndroidBlePermissions
import org.meshtastic.aether.debug.Diagnostics
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.ui.DeepLink
import org.meshtastic.aether.ui.IncomingLinks
import org.meshtastic.aether.ui.launchLogLevel
import org.meshtastic.aether.ui.launchPrompt
import org.meshtastic.aether.ui.parseDeepLink
import org.meshtastic.aether.ui.parseLaunchArgs
import org.meshtastic.aether.visual.ReducedMotion

class MainActivity : ComponentActivity() {
    private val accessibility by lazy { getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager }

    // TalkBack's touch exploration, kept current so the HUD stays open while a screen reader is reading it.
    private val screenReader = mutableStateOf(false)
    private val screenReaderListener =
        AccessibilityManager.TouchExplorationStateChangeListener { screenReader.value = it }
    private var bleRequester: (suspend () -> Boolean)? = null
    private var localNetworkRequester: (suspend () -> Boolean)? = null
    private var displayRate: DisplayRate? = null

    override fun onResume() {
        super.onResume()
        // Remove animations sets the animator scale to 0; the setting is changed outside the app, so a return reads it.
        ReducedMotion.enabled = !ValueAnimator.areAnimatorsEnabled()
    }

    override fun onDestroy() {
        displayRate?.stop()
        accessibility.removeTouchExplorationStateChangeListener(screenReaderListener)
        if (AndroidBlePermissions.request === bleRequester) AndroidBlePermissions.request = null
        if (AndroidLocalNetworkPermission.request === localNetworkRequester) {
            AndroidLocalNetworkPermission.request = null
        }
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        screenReader.value = accessibility.isTouchExplorationEnabled
        accessibility.addTouchExplorationStateChangeListener(screenReaderListener)
        registerPermissionRequesters()
        AndroidAppContext.context = applicationContext
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Log.i("keepawake", "screen-on flag set")
        var immersive = true
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val systemBars = WindowInsetsCompat.Type.systemBars()
        controller.hide(systemBars)
        val launchArgs = if (savedInstanceState == null) launchArgsFrom(intent) else emptyArray()
        // A link that reopens the window over a running session is acted on like one sent to the open window.
        if (savedInstanceState == null && Playback.sessions.isRunning) {
            deepLinkFrom(intent)?.let {
                IncomingLinks.post(it)
                intent.data = null
            }
        }
        Diagnostics.install(launchLogLevel(launchArgs))
        val isTelevision = isTelevision()
        displayRate = DisplayRate(this, isTelevision).also { it.start() }
        val spatial = xrSpatialHost(this)?.let { it::enter }
            ?: phoneArSpatialHost(this, isTelevision)?.let { it::enter }
        setContent {
            App(
                launch = launchOptions(launchArgs),
                host = HostWindow(
                    onToggleFullscreen = if (isTelevision) {
                        null
                    } else {
                        {
                            immersive = !immersive
                            if (immersive) controller.hide(systemBars) else controller.show(systemBars)
                        }
                    },
                    screenReaderActive = screenReader.value,
                    onEnterSpatial = spatial,
                    sessions = Playback.sessions,
                ),
            )
        }
        startPlaybackWhenRunning()
    }

    /** A deep link sent to the open window (the activity is singleTop). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLinkFrom(intent)?.let(IncomingLinks::post)
    }

    private fun isTelevision(): Boolean =
        (getSystemService(UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    private fun registerPermissionRequesters() {
        val permissionMutex = Mutex()
        var pending: CompletableDeferred<Boolean>? = null
        val launcher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            pending?.complete(granted.isNotEmpty() && granted.values.all { it })
        }
        val ask: suspend (Array<String>) -> Boolean = { permissions ->
            permissionMutex.withLock {
                val result = CompletableDeferred<Boolean>()
                pending = result
                try {
                    launcher.launch(permissions)
                    result.await()
                } finally {
                    pending = null
                }
            }
        }
        bleRequester = { ask(BLE_PERMISSIONS) }
        localNetworkRequester = { ask(arrayOf(LOCAL_NETWORK_PERMISSION)) }
        AndroidBlePermissions.request = bleRequester
        AndroidLocalNetworkPermission.request = localNetworkRequester
    }

    private fun startPlaybackWhenRunning() {
        // Android 12 and later refuse a foreground service started from the background, so a session that starts behind
        // another app (the auto-connect countdown) gets its service on the next return to the foreground.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                snapshotFlow { Playback.sessions.isRunning }.collect { running -> if (running) startPlayback() }
            }
        }
    }

    private fun startPlayback() {
        try {
            startForegroundService(Intent(this, PlaybackService::class.java))
        } catch (e: IllegalStateException) {
            Log.w("playback", "foreground service refused", e)
        }
    }
}

/**
 * The desktop flags, from intent extras, so a TV with no keyboard can be started from adb:
 * `am start -n org.meshtastic.aether/.MainActivity --es tcp host:port` (also `--es serial <port>`, `--ez demo true`,
 * `--ez replay true`, `--es brightness 40`, `--es tune tilt=8,wobble=2`, `--es wled wled.local`, `--ei wled_leds 120`,
 * `--ez ask true`, `--es log_level debug`, `--es mqtt <broker>` or `--ez mqtt true` for the public broker, with
 * `--es mqtt_topic msh/US`). A deep link's URI comes along as it would on the desktop command line.
 */
internal fun launchArgsFrom(intent: Intent?): Array<String> = buildList {
    if (intent == null) return@buildList
    if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let { add(it) }
    for ((extra, flag) in VALUE_EXTRAS) {
        extraText(intent, extra)?.let {
            add(flag)
            add(it)
        }
    }
    if (intent.getStringExtra("mqtt") == null && intent.getBooleanExtra("mqtt", false)) add("--mqtt")
    for ((extra, flag) in SWITCH_EXTRAS) {
        if (intent.getBooleanExtra(extra, false)) add(flag)
    }
}.toTypedArray()

/** A value extra as text: `--es brightness 40` and `--ei brightness 40` both give "40". */
private fun extraText(intent: Intent, extra: String): String? =
    intent.getStringExtra(extra) ?: if (intent.hasExtra(extra)) {
        intent.getIntExtra(extra, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.toString()
    } else {
        null
    }

private val VALUE_EXTRAS = listOf(
    "tcp" to "--tcp",
    "serial" to "--serial",
    "mqtt" to "--mqtt",
    "mqtt_topic" to "--mqtt-topic",
    "brightness" to "--brightness",
    "log_level" to "--log-level",
    "genre" to "--genre",
    "channels" to "--channels",
    "visual" to "--visual",
    "tune" to "--tune",
    "wled" to "--wled",
    "wled_leds" to "--wled-leds",
)

private val SWITCH_EXTRAS = listOf(
    "demo" to "--demo",
    "replay" to "--replay",
    "ask" to "--ask",
    "kiosk" to "--kiosk",
)

/** What the launch [args] ask of the app. */
private fun launchOptions(args: Array<String>): LaunchOptions {
    val launch = parseLaunchArgs(args)
    return LaunchOptions(
        link = launch.link,
        startupError = launch.error,
        brightness = launch.brightness,
        ask = launch.ask,
        prompt = launchPrompt(args),
        genre = launch.genre,
        channels = launch.channels,
        visual = launch.visual,
        kiosk = Playback.kiosk(launch.kiosk),
        tune = launch.tune,
        wled = launch.wled,
        wledLeds = launch.wledLeds,
    )
}

/** The deep link a VIEW intent carries, or null. */
private fun deepLinkFrom(intent: Intent?): DeepLink? =
    intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString?.let(::parseDeepLink)

private val BLE_PERMISSIONS: Array<String> =
    if (android.os.Build.VERSION.SDK_INT >= 31) {
        arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
    }
