package org.meshtastic.aether.debug

import org.meshtastic.aether.log.Log
import org.meshtastic.aether.log.LogSink
import org.meshtastic.aether.log.defaultLogFile
import java.awt.Desktop
import java.io.IOException

private const val TAG = "diagnostics"

/** The desktop already writes every line to its log file. */
internal actual fun diagnosticSinks(): List<LogSink> = emptyList()

/** Opens the folder that holds the log file, or logs where it is when the desktop cannot open folders. */
internal actual fun platformLogExport(): LogExport? = LogExport("Open log folder") {
    val folder = defaultLogFile().absoluteFile.parentFile
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(folder)
        } else {
            Log.i(TAG, "the log is in $folder")
        }
    } catch (e: IOException) {
        Log.w(TAG, "could not open $folder: ${e.message}")
    } catch (e: UnsupportedOperationException) {
        Log.w(TAG, "could not open $folder: ${e.message}")
    } catch (e: SecurityException) {
        Log.w(TAG, "could not open $folder: ${e.message}")
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "could not open $folder: ${e.message}")
    }
}
