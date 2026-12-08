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
    private val screenReaderListener = AccessibilityManager.TouchExplorationStateChangeListener { screenReader.value = it }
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
        if (AndroidLocalNetworkPermission.request === localNetworkRequester) AndroidLocalNetworkPermission.request = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        screenReader.value = accessibility.isTouchExplorationEnabled
        accessibility.addTouchExplorationStateChangeListener(screenReaderListener)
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
        AndroidAppContext.context = applicationContext
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Log.i("keepawake", "screen-on flag set")
        var immersive = true
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        val launchArgs = if (savedInstanceState == null) launchArgsFrom(intent) else emptyArray()
        val launch = parseLaunchArgs(launchArgs)
        // A link that reopens the window over a running session is acted on like one sent to the open window.
        if (savedInstanceState == null && Playback.sessions.isRunning) {
            deepLinkFrom(intent)?.let {
                IncomingLinks.post(it)
                intent.data = null
            }
        }
        Diagnostics.install(launchLogLevel(launchArgs))
        val isTelevision = (getSystemService(UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        displayRate = DisplayRate(this, isTelevision).also { it.start() }
        val spatial = xrSpatialHost(this)?.let { it::enter } ?: phoneArSpatialHost(this, isTelevision)?.let { it::enter }
        setContent {
            App(
                launch = LaunchOptions(
                    link = launch.link,
                    startupError = launch.error,
                    brightness = launch.brightness,
                    ask = launch.ask,
                    prompt = launchPrompt(launchArgs),
                    genre = launch.genre,
                    channels = launch.channels,
                    visual = launch.visual,
                    kiosk = Playback.kiosk(launch.kiosk),
                    tune = launch.tune,
                ),
                host = HostWindow(
                    onToggleFullscreen = if (isTelevision) {
                        null
                    } else {
                        {
                            immersive = !immersive
                            if (immersive) {
                                controller.hide(
                                    WindowInsetsCompat.Type.systemBars()
                                )
                            } else {
                                controller.show(WindowInsetsCompat.Type.systemBars())
                            }
                        }
                    },
                    screenReaderActive = screenReader.value,
                    onEnterSpatial = spatial,
                    sessions = Playback.sessions,
                ),
            )
        }
        // Android 12 and later refuse a foreground service started from the background, so a session that starts behind
        // another app (the auto-connect countdown) gets its service on the next return to the foreground.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                snapshotFlow { Playback.sessions.isRunning }.collect { running -> if (running) startPlayback() }
            }
        }
    }

    /** A deep link sent to the open window (the activity is singleTop). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLinkFrom(intent)?.let(IncomingLinks::post)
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
 * `am start -n org.meshtastic.aether/.MainActivity --es tcp host:port` (also `--es serial <port>`, `--ez demo true`, `--ez replay true`,
 * `--es brightness 40`, `--es tune tilt=8,wobble=2`, `--ez ask true`, `--es log_level debug`, `--es mqtt <broker>` or `--ez mqtt true` for the public broker, with
 * `--es mqtt_topic msh/US`). A deep link's URI comes along as it would on the desktop command line.
 */
internal fun launchArgsFrom(intent: android.content.Intent?): Array<String> = buildList {
    intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString?.let { add(it) }
    intent?.getStringExtra("tcp")?.let {
        add("--tcp")
        add(it)
    }
    intent?.getStringExtra("serial")?.let {
        add("--serial")
        add(it)
    }
    val mqtt = intent?.getStringExtra("mqtt")
    if (mqtt != null) {
        add("--mqtt")
        add(mqtt)
    } else if (intent?.getBooleanExtra("mqtt", false) == true) {
        add("--mqtt")
    }
    intent?.getStringExtra("mqtt_topic")?.let {
        add("--mqtt-topic")
        add(it)
    }
    intent?.getStringExtra("brightness")?.let {
        add("--brightness")
        add(it)
    }
    intent?.getStringExtra("log_level")?.let {
        add("--log-level")
        add(it)
    }
    intent?.getStringExtra("genre")?.let {
        add("--genre")
        add(it)
    }
    intent?.getStringExtra("channels")?.let {
        add("--channels")
        add(it)
    }
    intent?.getStringExtra("visual")?.let {
        add("--visual")
        add(it)
    }
    intent?.getStringExtra("tune")?.let {
        add("--tune")
        add(it)
    }
    if (intent?.getBooleanExtra("demo", false) == true) add("--demo")
    if (intent?.getBooleanExtra("replay", false) == true) add("--replay")
    if (intent?.getBooleanExtra("ask", false) == true) add("--ask")
    if (intent?.getBooleanExtra("kiosk", false) == true) add("--kiosk")
}.toTypedArray()

/** The deep link a VIEW intent carries, or null. */
private fun deepLinkFrom(intent: Intent?): DeepLink? =
    intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString?.let(::parseDeepLink)

private val BLE_PERMISSIONS: Array<String> =
    if (android.os.Build.VERSION.SDK_INT >= 31) {
        arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
    }
