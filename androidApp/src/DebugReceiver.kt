package org.meshtastic.aether

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.meshtastic.aether.debug.Diagnostics
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.visual.ScenePasses

private const val TAG = "diagnostics"
private const val ACTION_PREFIX = "org.meshtastic.aether.debug."

/**
 * adb hooks for a snapshot (or local) build; a release ignores them. The receiver needs the DUMP permission, which only
 * the shell and the system hold, so no app can send them. Name the package, which differs per build:
 *
 * ```
 * adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.DUMP
 * adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.CHECK_UPDATE
 * adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.LOG_LEVEL --es level debug
 * adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.PASSES --es off background,halos
 * ```
 *
 * Each logs its answer under the `MeshtasticAether` logcat tag; DUMP also returns the report as the broadcast's data.
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Diagnostics.enabled) return
        if (AndroidAppContext.context == null) AndroidAppContext.context = context.applicationContext
        Diagnostics.install()
        when (intent.action?.removePrefix(ACTION_PREFIX)) {
            "DUMP" -> resultData = Diagnostics.dump(Playback.sessions)
            "CHECK_UPDATE" -> Diagnostics.checkForUpdate()
            "LOG_LEVEL" -> {
                val level = intent.getStringExtra("level").orEmpty()
                if (!Diagnostics.setLogLevel(
                        level
                    )
                ) {
                    Log.w(TAG, "not a log level: \"$level\"; use debug, info, warn or error")
                }
            }
            "PASSES" -> {
                val off = intent.getStringExtra("off").orEmpty()
                if (!Diagnostics.setScenePassesOff(off)) {
                    Log.w(TAG, "not a scene pass in \"$off\"; use ${ScenePasses.NAMES.joinToString(",")}")
                }
            }
            else -> Log.w(TAG, "unknown debug action ${intent.action}")
        }
    }
}
