package org.meshtastic.aether.debug

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.meshtastic.aether.SessionHost
import org.meshtastic.aether.log.Level
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.log.LogSink
import org.meshtastic.aether.log.parseLevel
import org.meshtastic.aether.ui.EngineStatus
import org.meshtastic.aether.ui.appUpdater
import org.meshtastic.aether.update.BuildInfo
import org.meshtastic.aether.update.Channel
import org.meshtastic.aether.update.UpdateState
import org.meshtastic.aether.visual.ScenePasses

private const val TAG = "diagnostics"

/**
 * The extra diagnostics a snapshot (or local) build carries and a release never does: debug logging, a log the person
 * can share from Settings > About, and the hooks a host wires to adb or the command line. A snapshot stays a release
 * build otherwise (R8, not debuggable), since a debuggable build runs several times slower on a TV.
 */
object Diagnostics {
    /** On for a snapshot and a local build; a release has none of it. */
    val enabled: Boolean get() = enabledFor(BuildInfo.CHANNEL)

    internal fun enabledFor(channel: Channel): Boolean = channel != Channel.RELEASE

    private var installed = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Sets the log level for the process: [requested] (a `--log-level` flag) wins, else Debug in a diagnostics build
     * and Info in a release. A diagnostics build also keeps the recent lines for [logExport]. A later call changes only
     * a [requested] level.
     */
    fun install(requested: Level? = null) {
        if (installed) {
            requested?.let { Log.minLevel = it }
            return
        }
        installed = true
        Log.minLevel = requested ?: if (enabled) Level.Debug else Level.Info
        if (enabled) Log.sinks = Log.sinks + diagnosticSinks()
        Log.i(TAG, "Aether ${BuildInfo.VERSION} (${BuildInfo.CODE}, ${BuildInfo.CHANNEL}) log level ${Log.minLevel}")
    }

    /** Sets the log level from its name; false, and nothing changes, for a name that is not a level. */
    /** Turns off the flat scene's draw passes named in [names] (comma-separated, empty for none), for measuring. */
    fun setScenePassesOff(names: String): Boolean {
        if (!ScenePasses.setOff(names)) return false
        Log.i(TAG, "scene passes off: ${ScenePasses.describeOff()}")
        return true
    }

    fun setLogLevel(name: String): Boolean {
        val level = parseLevel(name) ?: return false
        Log.minLevel = level
        Log.i(TAG, "log level $level")
        return true
    }

    /** Logs [report] for the session [sessions] runs, at Info so it shows at any level, and returns it. */
    fun dump(sessions: SessionHost?): String {
        val running = sessions?.running
        val transport = running?.session?.let { it.transport?.name ?: "Replay" }
        val text = report(appUpdater?.update?.value, running?.engine?.status, transport, sessions?.paused)
        text.lineSequence().forEach { Log.i(TAG, it) }
        return text
    }

    /** Checks for an update now, whatever the schedule; the answer lands in the log and in Settings > About. */
    fun checkForUpdate() {
        val updater = appUpdater
        if (updater == null) {
            Log.i(TAG, "no updater in this build")
            return
        }
        scope.launch { Log.i(TAG, "update check: ${updater.check()}") }
    }

    /** The log export this platform offers, or null where it has none or the build is a release. */
    val logExport: LogExport? get() = if (enabled) platformLogExport() else null
}

/**
 * What [Diagnostics.dump] says: the build, the update check, and the running session's link, music and parameters.
 * Node names and positions never appear.
 */
internal fun report(update: UpdateState?, status: EngineStatus?, session: String?, paused: Boolean?): String =
    buildString {
        appendLine("build ${BuildInfo.VERSION} code=${BuildInfo.CODE} channel=${BuildInfo.CHANNEL}")
        appendLine("update ${update?.let(::describeUpdate) ?: "none in this build"}")
        if (status == null) {
            append("session none")
            return@buildString
        }
        appendLine("session ${session ?: "?"} paused=${paused ?: false} link=${status.link} nodes=${status.nodes}")
        appendLine("music ${status.key} ${status.mode} section=${status.section} turning=${status.turningDirection}")
        status.error?.let { appendLine("error $it") }
        status.params.describe(status.turningDirection).forEachIndexed { i, row ->
            if (i > 0) appendLine()
            append("param ${row.name}=${row.value}${row.unit} ${row.driverText}")
        }
    }

private fun describeUpdate(state: UpdateState): String = when (state) {
    is UpdateState.Available -> "available ${state.latest.version} (${state.latest.code})"
    is UpdateState.UpToDate -> "up to date with ${state.latest.version} (${state.latest.code})"
    else -> state.toString()
}

/** A way to get the log out of the app: its button label and what it does. */
class LogExport(val label: String, val run: () -> Unit)

/** Extra sinks a diagnostics build adds, such as the recent lines a share reads. */
internal expect fun diagnosticSinks(): List<LogSink>

internal expect fun platformLogExport(): LogExport?
