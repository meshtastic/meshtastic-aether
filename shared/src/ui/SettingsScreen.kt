@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.meshtastic.aether.update.BuildInfo
import org.meshtastic.aether.update.UpdateState
import org.meshtastic.aether.update.UpdateTrack
import org.meshtastic.aether.update.Updater

private val SettingsWidth = 640.dp

/** What the snapshot switch says while [track] is followed. */
internal fun trackDetail(track: UpdateTrack): String = when (track) {
    UpdateTrack.Release -> "Tagged releases only; switching back never downgrades this build"
    UpdateTrack.Snapshot -> "Every build of main that passes its checks"
}

/** What the check row says about [state] for the build that is running as [runningCode]. */
internal fun checkStatus(state: UpdateState, runningCode: Long = BuildInfo.CODE): String = when (state) {
    UpdateState.Idle -> "Not checked yet"
    UpdateState.Checking -> "Checking"
    // A snapshot ahead of the newest release is not "up to date with" an older version.
    is UpdateState.UpToDate -> if (state.latest.code < runningCode) {
        "Nothing newer than this build; the latest is ${state.latest.version}"
    } else {
        "Up to date with ${state.latest.version}"
    }
    is UpdateState.Available -> "Aether ${state.latest.version} is ready"
    UpdateState.NothingPublished -> "Nothing is published on this track yet"
    UpdateState.Failed -> "Couldn't check for updates. Check the network connection and try again."
}

/** What the update controls edit: the [updater], the [track] it follows, and [onTrack] to follow another. */
@Stable
internal class TrackedUpdates(
    val updater: Updater,
    val track: UpdateTrack,
    val onTrack: (UpdateTrack) -> Unit,
    /** False on a TV, which has no browser to open the download page in. */
    val canBrowse: Boolean = true,
)

/**
 * The settings list's topics, in order; MIDI output only where Aether can play to MIDI, and the Debug Panel only while
 * a session plays.
 */
internal enum class SettingsTopic(val title: String) {
    Midi("MIDI output"),
    Debug("Debug Panel"),
    About("About"),
}

/**
 * What the settings panes show. [updates] is null where updates come another way (an app store, iOS, the web) or on a
 * local build, and About then shows the version alone. [midi] is null where Aether cannot play to MIDI, and [debug],
 * which reads the running session's status, is null while none plays; the list leaves out a topic it has nothing for.
 */
@Stable
internal class SettingsContent(
    val updates: TrackedUpdates?,
    val midi: MidiSettingsState?,
    val debug: (() -> EngineStatus)? = null,
) {
    val topics: List<SettingsTopic>
        get() = SettingsTopic.entries.filter {
            when (it) {
                SettingsTopic.Midi -> midi != null
                SettingsTopic.Debug -> debug != null
                SettingsTopic.About -> true
            }
        }
}

/** The one-line summary under a topic in the list. */
internal fun topicSummary(topic: SettingsTopic, content: SettingsContent): String = when (topic) {
    SettingsTopic.Midi -> content.midi?.choice?.output ?: "Off"
    SettingsTopic.Debug -> "Each parameter's live value"
    SettingsTopic.About -> "Version, updates, licenses and links"
}

/** How Settings is driven: [focusBack] puts focus on Back for a remote or keyboard, [tooltips] for a pointer. */
@Immutable
internal class PaneInput(val focusBack: Boolean = false, val tooltips: Boolean = false)

/**
 * How a settings pane sits: [onBack] leaves it, [input] says how it is driven, and [showBack] is false for a topic
 * beside its list, whose list's Back closes settings.
 */
@Immutable
internal class PaneChrome(val onBack: () -> Unit, val input: PaneInput = PaneInput(), val showBack: Boolean = true)

/**
 * The settings list, the list pane of the settings scene: one row per topic, [selected] marked while shown beside.
 * The rows navigate, so they read as buttons; a selectable row would read as a radio button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsList(
    content: SettingsContent,
    selected: SettingsTopic?,
    onTopic: (SettingsTopic) -> Unit,
    chrome: PaneChrome,
    modifier: Modifier = Modifier,
) {
    SettingsScaffold("Settings", chrome, modifier) {
        val topics = content.topics
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            topics.forEachIndexed { index, topic ->
                val shown = topic == selected
                SegmentedListItem(
                    onClick = { onTopic(topic) },
                    shapes = ListItemDefaults.segmentedShapes(index, topics.size),
                    modifier = Modifier.semantics {
                        role = Role.Button
                        this.selected = shown
                    },
                    colors = if (shown) {
                        ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    } else {
                        ListItemDefaults.segmentedColors()
                    },
                    supportingContent = { Text(topicSummary(topic, content)) },
                    content = { Text(topic.title) },
                )
            }
        }
    }
}

/** One topic's settings, the detail pane of the settings scene. */
@Composable
internal fun SettingsTopicPane(
    topic: SettingsTopic,
    content: SettingsContent,
    chrome: PaneChrome,
    modifier: Modifier = Modifier,
) {
    SettingsScaffold(topic.title, chrome, modifier) {
        when (topic) {
            SettingsTopic.Midi -> content.midi?.let { MidiSettings(it) }
            SettingsTopic.Debug -> content.debug?.let { DebugPanel(it()) }
            SettingsTopic.About -> AboutSection(content.updates)
        }
    }
}

/** A settings pane: a collapsing title bar with Back, over a scrolling column held to a readable width. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsScaffold(title: String, chrome: PaneChrome, modifier: Modifier, body: @Composable () -> Unit) {
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(chrome.showBack) { if (chrome.input.focusBack && chrome.showBack) backFocus.requestFocus() }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Column(modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)) {
        LargeFlexibleTopAppBar(
            title = { Text(title, Modifier.semantics { heading() }) },
            navigationIcon = {
                if (chrome.showBack) {
                    HudTooltip("Back", chrome.input.tooltips) {
                        IconButton(
                            chrome.onBack,
                            Modifier.focusRequester(backFocus).semantics { contentDescription = "Back" },
                        ) { HudIcon(HudIcons.Back) }
                    }
                }
            },
            scrollBehavior = scrollBehavior,
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = SettingsWidth).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = ScreenGutter, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                body()
            }
        }
    }
}

/**
 * The running version. With an updater, tapping it checks for a newer build, a switch follows snapshots, and an
 * offered build lists what changed and, where this platform can install it, gets its install button; without one it
 * opens the releases page.
 */
@Composable
private fun VersionSection(updates: TrackedUpdates?) {
    if (updates == null) {
        val uriHandler = LocalUriHandler.current
        SegmentedListItem(
            onClick = { uriHandler.openUri("$SOURCE_URL/releases") },
            shapes = ListItemDefaults.segmentedShapes(0, 1),
            supportingContent = { Text("Aether ${BuildInfo.VERSION}") },
            content = { Text("Version") },
        )
        return
    }
    val updater = updates.updater
    val state by updater.update.collectAsState()
    val scope = rememberCoroutineScope()
    val snapshot = updates.track == UpdateTrack.Snapshot
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        SegmentedListItem(
            onClick = { scope.launch { updater.check() } },
            shapes = ListItemDefaults.segmentedShapes(0, 2),
            enabled = state != UpdateState.Checking,
            trailingContent = { if (state == UpdateState.Checking) LoadingIndicator(Modifier.padding(4.dp)) },
            supportingContent = { Text(checkStatus(state), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            content = { Text("Aether ${BuildInfo.VERSION}") },
        )
        SegmentedListItem(
            checked = snapshot,
            onCheckedChange = { updates.onTrack(if (it) UpdateTrack.Snapshot else UpdateTrack.Release) },
            modifier = Modifier.semantics { role = Role.Switch },
            shapes = ListItemDefaults.segmentedShapes(1, 2),
            trailingContent = { Switch(checked = snapshot, onCheckedChange = null) },
            supportingContent = { Text(trackDetail(updates.track)) },
            content = { Text("Snapshot builds") },
        )
    }
    (state as? UpdateState.Available)?.let { WhatsNewList(it.changes) }
    offered(state)?.let { UpdateActions(updater, it, updates.canBrowse) }
}

private const val SOURCE_URL = "https://github.com/meshtastic/meshtastic-aether"
private const val NOTICE_URL = "$SOURCE_URL/blob/main/NOTICE"
private const val WEBSITE_URL = "https://meshtastic.org"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
private const val PRIVACY_URL = "https://meshtastic.org/docs/legal/privacy/"
private const val TRADEMARK_URL = "https://meshtastic.org/docs/legal/licensing-and-trademark/"
private const val CONDUCT_URL = "https://meshtastic.org/docs/legal/conduct/"

internal const val COPYRIGHT_NOTICE = "Meshtastic® Copyright Meshtastic LLC. " +
    "Meshtastic® is a registered trademark of Meshtastic LLC. Aether is a Meshtastic project."
internal const val LICENSE_NOTICE = "Free software under the GNU General Public License v3 or later, " +
    "with no warranty. You may redistribute it under the same license."

/** The version and its updates, the project's links, then who owns the name and under what license it is shared. */
@Composable
private fun AboutSection(updates: TrackedUpdates?) {
    VersionSection(updates)
    val uriHandler = LocalUriHandler.current
    val links = listOf(
        "Source code" to ("github.com/meshtastic/meshtastic-aether" to SOURCE_URL),
        "Meshtastic website" to ("meshtastic.org" to WEBSITE_URL),
        "License" to ("GNU General Public License v3" to LICENSE_URL),
        "Acknowledgements" to ("Ported code and its notices" to NOTICE_URL),
        "Privacy policy" to ("meshtastic.org/docs/legal/privacy" to PRIVACY_URL),
        "Licensing and trademark" to ("meshtastic.org/docs/legal/licensing-and-trademark" to TRADEMARK_URL),
        "Code of conduct" to ("meshtastic.org/docs/legal/conduct" to CONDUCT_URL),
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        links.forEachIndexed { index, (title, detail) ->
            SegmentedListItem(
                onClick = { uriHandler.openUri(detail.second) },
                shapes = ListItemDefaults.segmentedShapes(index, links.size),
                supportingContent = { Text(detail.first) },
                content = { Text(title) },
            )
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (notice in listOf(COPYRIGHT_NOTICE, LICENSE_NOTICE)) {
            Text(
                notice,
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
