package org.meshtastic.aether

import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import org.meshtastic.aether.debug.Diagnostics
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.visual.ReducedMotion
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityReduceMotionStatusDidChangeNotification
import platform.UIKit.UIApplication

fun viewController() = ComposeUIViewController {
    remember {
        Diagnostics.install()
        UIApplication.sharedApplication.idleTimerDisabled = true
        Log.i("keepawake", "idle timer disabled: ${UIApplication.sharedApplication.idleTimerDisabled}")
        // Reduce Motion, kept current as the viewer changes it.
        ReducedMotion.enabled = UIAccessibilityIsReduceMotionEnabled()
        NSNotificationCenter.defaultCenter.addObserverForName(
            UIAccessibilityReduceMotionStatusDidChangeNotification,
            null,
            NSOperationQueue.mainQueue,
        ) { _ -> ReducedMotion.enabled = UIAccessibilityIsReduceMotionEnabled() }
    }
    App()
}
