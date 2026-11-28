package org.meshtastic.aether

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import org.meshtastic.aether.ui.IncomingLinks

/** A deep link sent to the open window, once the app has started: the connect screen, asking about its connection. */
@Composable
internal fun IncomingLink(app: AppSession, started: Boolean, backStack: MutableList<Screen>) {
    val incoming = IncomingLinks.next
    LaunchedEffect(incoming, started) {
        if (!started || incoming == null) return@LaunchedEffect
        IncomingLinks.take()?.let(app::open)
        backStack.reset(Screen.Connect)
    }
}
