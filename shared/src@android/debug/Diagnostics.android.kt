package org.meshtastic.aether.debug

import android.content.ActivityNotFoundException
import android.content.Intent
import org.meshtastic.aether.AndroidAppContext
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.log.LogSink

private const val TAG = "diagnostics"

/** The recent lines a share sends: logcat is not readable from the app, so a diagnostics build keeps its own copy. */
internal val recentLines = RecentLines(SHARED_LINES, SHARED_CHARS)

/** The newest lines, bounded by count and characters so a share stays well under the binder's 1 MB limit. */
private const val SHARED_LINES = 2000
private const val SHARED_CHARS = 256 * 1024

internal actual fun diagnosticSinks(): List<LogSink> = listOf(LogSink { _, line -> recentLines.add(line) })

internal actual fun platformLogExport(): LogExport? = LogExport("Share log") {
    val context = AndroidAppContext.context ?: return@LogExport
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Aether log")
        .putExtra(Intent.EXTRA_TEXT, recentLines.text())
    try {
        context.startActivity(Intent.createChooser(send, "Share log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        // A TV may have nothing to share to; adb logcat still has every line.
        Log.w(TAG, "nothing can take the log: ${e.message}")
    }
}
