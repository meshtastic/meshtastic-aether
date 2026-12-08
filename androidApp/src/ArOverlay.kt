package org.meshtastic.aether

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.meshtastic.aether.ui.SpatialHud
import org.meshtastic.aether.ui.ViewLight
import org.meshtastic.aether.visual.SpatialSource

private const val PREFS = "phone_ar"
private const val PREF_BRIGHTNESS = "camera_brightness"
private const val HINT_ALPHA = 0.8f

/** The HUD's idle time: the controls hide after this long untouched. */
private const val CONTROLS_IDLE_MS = 15_000L
private const val CONTROLS_FADE_IN_MS = 200L
private const val CONTROLS_FADE_OUT_MS = 500L
private const val TEXT_PAD_DP = 16
private const val DISCLOSURE_TEXT_SP = 11f
private const val TEXT_SHADOW_RADIUS = 4f

/**
 * The hint, the shared spatial bar and the disclosure laid over the camera surface. A tap shows them or hides them, and
 * they hide themselves after a while untouched, like the flat HUD.
 */
internal class ArOverlay(
    private val activity: ComponentActivity,
    private val source: SpatialSource,
    private val renderer: PhoneArRenderer,
) {
    private val hint = TextView(activity)
    private val handler = Handler(Looper.getMainLooper())
    private var controls: List<View> = emptyList()
    private var visible = false
    private val hideTask = Runnable { hide() }

    /** Adds the overlay over what [root] holds, the controls clear of the camera cutout and the system bars. */
    fun addTo(root: FrameLayout) {
        val pad = (TEXT_PAD_DP * activity.resources.displayMetrics.density).toInt()
        hint.setText(R.string.ar_hint)
        val disclosure = TextView(activity).apply {
            setText(R.string.ar_disclosure)
            textSize = DISCLOSURE_TEXT_SP
        }
        for (text in listOf(hint, disclosure)) style(text, pad)
        val bottom = bottomBar(pad, disclosure)
        controls = listOf(hint, bottom)
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        root.addView(hint, FrameLayout.LayoutParams(match, wrap, Gravity.TOP))
        root.addView(bottom, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            val safe = insets.getInsets(bars)
            (hint.layoutParams as FrameLayout.LayoutParams).setMargins(safe.left, safe.top, safe.right, 0)
            (bottom.layoutParams as FrameLayout.LayoutParams).setMargins(safe.left, 0, safe.right, safe.bottom)
            hint.requestLayout()
            bottom.requestLayout()
            insets
        }
    }

    fun setHint(@StringRes text: Int) = hint.setText(text)

    fun toggle() {
        if (visible) hide() else show()
    }

    fun show() {
        handler.removeCallbacks(hideTask)
        visible = true
        for (view in controls) {
            view.animate().cancel()
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(CONTROLS_FADE_IN_MS).start()
        }
        handler.postDelayed(hideTask, CONTROLS_IDLE_MS)
    }

    fun release() = handler.removeCallbacksAndMessages(null)

    private fun hide() {
        handler.removeCallbacksAndMessages(null)
        // An open popout on the bar holds it up, like the flat HUD.
        if (source.barHeld) {
            handler.postDelayed(hideTask, CONTROLS_IDLE_MS)
            return
        }
        visible = false
        for (view in controls) {
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .setDuration(CONTROLS_FADE_OUT_MS)
                .withEndAction { view.visibility = View.INVISIBLE }
                .start()
        }
    }

    private fun style(text: TextView, pad: Int) {
        text.setTextColor(Color.WHITE)
        text.alpha = HINT_ALPHA
        text.setShadowLayer(TEXT_SHADOW_RADIUS, 0f, 0f, Color.BLACK)
        text.gravity = Gravity.CENTER
        text.setPadding(pad, pad, pad, pad)
    }

    /** The shared spatial bar: the HUD's volume and headphones, and a brightness slider for the camera image. */
    private fun bottomBar(pad: Int, disclosure: TextView): LinearLayout {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val light = ViewLight(
            prefs.getFloat(PREF_BRIGHTNESS, DEFAULT_CAMERA_BRIGHTNESS),
            apply = { renderer.cameraBrightness = it },
            save = { prefs.edit().putFloat(PREF_BRIGHTNESS, it).apply() },
        )
        renderer.cameraBrightness = light.level
        val bar = ComposeView(activity).apply {
            setContent { SpatialHud(source, light, onExit = source::close) }
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, pad, 0, 0)
            addView(bar, LinearLayout.LayoutParams(wrap, wrap))
            addView(disclosure, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap))
        }
    }
}
