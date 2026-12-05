@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.meshtastic.aether.debug.LogExport
import org.meshtastic.aether.update.BuildInfo
import org.meshtastic.aether.update.UpdateState
import org.meshtastic.aether.update.Updater

private val SettingsWidth = 640.dp

/** What the check row says about [state] for the build that is running as [runningCode]. */
internal fun checkStatus(state: UpdateState, runningCode: Long = BuildInfo.CODE): String = when (state) {
    UpdateState.Idle -> "Not checked"
    UpdateState.Checking -> "Checking"
    // A build newer than its channel's newest (a dispatch rebuilt it, or the release lags) is not "up to date with" it.
    is UpdateState.UpToDate -> if (state.latest.code < runningCode) {
        "Nothing newer than this build; the latest is ${state.latest.version}"
    } else {
        "Up to date with ${state.latest.version}"
    }
    is UpdateState.Available -> "Aether ${state.latest.version} is ready"
    UpdateState.NothingPublished -> "Nothing is published for this build"
    UpdateState.Failed -> "Couldn't check for updates. Check the network connection and try again."
}

/** What the update controls show: the [updater], which follows the build's own channel. */
@Stable
internal class TrackedUpdates(
    val updater: Updater,
    /** False on a TV, which has no browser to open the download page in. */
    val canBrowse: Boolean = true,
)

/**
 * The settings list's topics, in order; MIDI output only where Aether can play to MIDI, Lights only where it can reach
 * network lights, and the Debug Panel only while a session plays.
 */
internal enum class SettingsTopic(val title: String) {
    Speakers("Speakers"),
    Midi("MIDI output"),
    Lights("Lights"),
    Debug("Debug Panel"),
    Appearance("Appearance"),
    About("About"),
}

/** What Aether also plays to besides the speakers; each is null where this platform has none. */
@Stable
internal class SettingsOutputs(
    /** The MIDI output; null where Aether cannot play to MIDI. */
    val midi: MidiSettingsState? = null,
    /** The network lights; null where Aether cannot reach them. */
    val lights: LightSettingsState? = null,
)

/**
 * What the settings panes show. [updates] is null where updates come another way (an app store, iOS, the web) or on a
 * local build, and About then shows the version alone. [outputs] holds what Aether also plays to, and [debug], which
 * reads the running session's status, is null while none plays; the list leaves out a topic it has nothing for.
 */
@Stable
internal class SettingsContent(
    val updates: TrackedUpdates?,
    val outputs: SettingsOutputs = SettingsOutputs(),
    val debug: DebugContent? = null,
    /** The speakers chosen and the ones the running session's output took; null leaves the topic out. */
    val speakers: SpeakersState? = null,
    /** A snapshot or local build's way to get the log out, shown in About; null in a release or where there is none. */
    val logExport: LogExport? = null,
    /** The pane opacity; null leaves the topic out. */
    val appearance: AppearanceState? = null,
) {
    val midi: MidiSettingsState? get() = outputs.midi
    val lights: LightSettingsState? get() = outputs.lights

    val topics: List<SettingsTopic>
        get() = SettingsTopic.entries.filter {
            when (it) {
                SettingsTopic.Speakers -> speakers != null
                SettingsTopic.Midi -> midi != null
                SettingsTopic.Lights -> lights != null
                SettingsTopic.Debug -> debug != null
                SettingsTopic.Appearance -> appearance != null
                SettingsTopic.About -> true
            }
        }
}

/** The one-line summary under a topic in the list. */
internal fun topicSummary(topic: SettingsTopic, content: SettingsContent): String = when (topic) {
    SettingsTopic.Speakers -> content.speakers?.choice?.let(::speakersLabel).orEmpty()
    SettingsTopic.Midi -> content.midi?.choice?.output ?: "Off"
    SettingsTopic.Lights -> content.lights?.choice?.target ?: "Off"
    SettingsTopic.Debug -> "Each parameter's live value"
    SettingsTopic.Appearance -> content.appearance?.let { "Pane opacity ${opacityLabel(it.opacity)}" }.orEmpty()
    SettingsTopic.About -> "Version, updates, licenses and links"
}

/** How Settings is driven: [tooltips] for a keyboard and pointer. */
@Immutable
internal class PaneInput(val tooltips: Boolean = false)

/**
 * How a settings pane sits: [onBack] leaves it, [input] says how it is driven, [showBack] is false for a topic beside
 * its list, whose list's Back closes settings, and [opacity] is how much of its background covers the scene.
 */
@Immutable
internal class PaneChrome(
    val onBack: () -> Unit,
    val input: PaneInput = PaneInput(),
    val showBack: Boolean = true,
    val opacity: Float = 1f,
)

/**
 * A pane's background over the scene: the surface at [opacity], so the scene shows through it while its text and
 * controls stay opaque.
 */
@Composable
internal fun Modifier.paneBackground(opacity: Float): Modifier =
    background(MaterialTheme.colorScheme.surface.copy(alpha = opacity))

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
        val rows = remember(topics) { topics.associateWith { FocusRequester() } }
        var lastShown by remember { mutableStateOf<SettingsTopic?>(null) }
        val television = LocalTelevision.current
        // A remote starts on a topic rather than the bar's Back, and returns to the topic it left.
        LaunchedEffect(selected) {
            if (selected != null) lastShown = selected
            if (television) rows[selected ?: lastShown ?: topics.firstOrNull()]?.requestFocus()
        }
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            topics.forEachIndexed { index, topic ->
                val shown = topic == selected
                SegmentedListItem(
                    onClick = { onTopic(topic) },
                    shapes = ListItemDefaults.segmentedShapes(index, topics.size),
                    modifier = Modifier.focusRequester(rows.getValue(topic)).semantics {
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
            SettingsTopic.Speakers -> content.speakers?.let { SpeakerSettings(it) }
            SettingsTopic.Midi -> content.midi?.let { MidiSettings(it) }
            SettingsTopic.Lights -> content.lights?.let { LightSettings(it) }
            SettingsTopic.Debug -> content.debug?.let { DebugPanel(it.status(), pins = it.pins) }
            SettingsTopic.Appearance -> content.appearance?.let { AppearanceSettings(it) }
            SettingsTopic.About -> AboutSection(content.updates, content.logExport)
        }
    }
}

/**
 * A settings pane: a collapsing title bar with Back, over a scrolling column held to a readable width, on a background
 * at the chrome's opacity. The bar is clear so it shares that background rather than covering the scene twice.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsScaffold(title: String, chrome: PaneChrome, modifier: Modifier, body: @Composable () -> Unit) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Column(
        modifier.fillMaxSize().paneBackground(chrome.opacity).nestedScroll(scrollBehavior.nestedScrollConnection),
    ) {
        LargeFlexibleTopAppBar(
            title = { Text(title, Modifier.semantics { heading() }) },
            navigationIcon = {
                if (chrome.showBack) {
                    HudTooltip("Back", chrome.input.tooltips) {
                        IconButton(
                            chrome.onBack,
                            Modifier.semantics { contentDescription = "Back" },
                        ) { HudIcon(HudIcons.Back) }
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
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
 * The running version. With an updater, tapping it checks for a newer build on the build's own channel, and an
 * offered build lists what changed and, where this platform can install it, gets its install button; without one it
 * opens the releases page.
 */
@Composable
private fun VersionSection(updates: TrackedUpdates?) {
    if (updates == null) {
        val version = "Aether ${BuildInfo.VERSION}"
        LinkItem("Version", version, "$SOURCE_URL/releases", ListItemDefaults.segmentedShapes(0, 1), version)
        return
    }
    val updater = updates.updater
    val state by updater.update.collectAsState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        SegmentedListItem(
            onClick = { scope.launch { updater.check() } },
            shapes = ListItemDefaults.segmentedShapes(0, 1),
            enabled = state != UpdateState.Checking,
            trailingContent = { if (state == UpdateState.Checking) LoadingIndicator(Modifier.padding(4.dp)) },
            supportingContent = { Text(checkStatus(state), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            content = { Text("Aether ${BuildInfo.VERSION}") },
        )
    }
    (state as? UpdateState.Available)?.let { WhatsNewList(it.changes) }
    offered(state)?.let { UpdateActions(updater, it, updates.canBrowse) }
}

private const val SOURCE_URL = "https://github.com/meshtastic/meshtastic-aether"
private const val NOTICE_URL = "$SOURCE_URL/blob/main/NOTICE"
private const val DOCS_URL = "https://meshtastic.github.io/meshtastic-aether/"
private const val WEBSITE_URL = "https://meshtastic.org"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
private const val PRIVACY_URL = "https://meshtastic.org/docs/legal/privacy/"
private const val TRADEMARK_URL = "https://meshtastic.org/docs/legal/licensing-and-trademark/"
private const val CONDUCT_URL = "https://meshtastic.org/docs/legal/conduct/"

internal const val COPYRIGHT_NOTICE = "Meshtastic® Copyright Meshtastic LLC. " +
    "Meshtastic® is a registered trademark of Meshtastic LLC. Aether is a Meshtastic project."
internal const val LICENSE_NOTICE = "Free software under the GNU General Public License v3 or later, " +
    "with no warranty. You may redistribute it under the same license."

/**
 * A row that opens [url]. A television has no browser to open it in, so there the D-pad skips the row and it shows
 * the bare address (or [tvLabel]) for typing elsewhere.
 */
@Composable
private fun LinkItem(
    title: String,
    label: String,
    url: String,
    shapes: ListItemShapes,
    tvLabel: String = address(url),
) {
    val television = LocalTelevision.current
    val uriHandler = LocalUriHandler.current
    val shown = if (television) tvLabel else label
    SegmentedListItem(
        onClick = { val _ = runCatching { uriHandler.openUri(url) } },
        shapes = shapes,
        modifier = if (television) {
            Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { contentDescription = "$title, $shown" }
        } else {
            Modifier
        },
        supportingContent = { Text(shown) },
        content = { Text(title) },
    )
}

/** "https://www.gnu.org/licenses/gpl-3.0.html" as "gnu.org/licenses/gpl-3.0.html". */
internal fun address(url: String): String = url.substringAfter("://").removePrefix("www.").removeSuffix("/")

/** The version and its updates, the project's links, then who owns the name and under what license it is shared. */
@Composable
private fun AboutSection(updates: TrackedUpdates?, logExport: LogExport?) {
    VersionSection(updates)
    logExport?.let { export ->
        SegmentedListItem(
            onClick = export.run,
            shapes = ListItemDefaults.segmentedShapes(0, 1),
            supportingContent = { Text("The recent log, for a bug report") },
            content = { Text(export.label) },
        )
    }
    val links = listOf(
        "Documentation" to ("meshtastic.github.io/meshtastic-aether" to DOCS_URL),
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
            LinkItem(title, detail.first, detail.second, ListItemDefaults.segmentedShapes(index, links.size))
        }
    }
    // On a TV the D-pad skips the links, so the notices are a stop of their own: reaching them scrolls the links past.
    val stop = if (LocalTelevision.current) Modifier.focusable() else Modifier
    Column(
        Modifier.fillMaxWidth().then(stop).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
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
