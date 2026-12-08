package org.meshtastic.aether

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.visual.DisplayRefresh

/**
 * Asks for the window's display at its highest refresh rate and keeps [DisplayRefresh] on the rate it actually runs at.
 *
 * Android leaves an app that votes for no rate at whatever the system prefers, which on a 120 Hz phone is often 60 once
 * the screen has gone untouched, though the scene animates every frame. The window asks for the mode with the most
 * hertz at the current resolution, so nothing rescales. A TV keeps the mode it has: switching an HDMI mode blanks the
 * picture, and a TV's top rate is its current one. The reported rate follows the display, so a battery saver or a
 * thermal cap that holds the panel at 60 tells the node budget so.
 */
internal class DisplayRate(private val activity: Activity, private val isTelevision: Boolean) {
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == display()?.displayId) report()
        }
    }

    fun start() {
        if (!isTelevision) requestFastest()
        report()
        displays?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        displays?.unregisterDisplayListener(listener)
    }

    private fun display(): Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.display
    } else {
        @Suppress("DEPRECATION") // The only way to the window's display before API 30.
        activity.windowManager.defaultDisplay
    }

    private fun requestFastest() {
        val display = display() ?: return
        val current = display.mode
        val fastest = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate }
        val attrs = activity.window.attributes
        if (fastest != null && attrs.preferredDisplayModeId != fastest.modeId) {
            attrs.preferredDisplayModeId = fastest.modeId
            activity.window.attributes = attrs
            Log.i(TAG, "asked for mode ${fastest.modeId} at ${fastest.refreshRate} Hz (was ${current.refreshRate} Hz)")
        }
    }

    private fun report() {
        val hz = display()?.refreshRate ?: return
        if (hz == DisplayRefresh.hz) return
        DisplayRefresh.hz = hz
        Log.i(TAG, "display refresh $hz Hz")
    }

    private companion object {
        const val TAG = "display"
    }
}
