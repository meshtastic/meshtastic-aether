package org.meshtastic.aether.update

import kotlinx.coroutines.flow.StateFlow

const val REPOSITORY_URL = "https://github.com/meshtastic/meshtastic-aether"

private const val RELEASES_API = "https://api.github.com/repos/meshtastic/meshtastic-aether/releases"

/**
 * The GitHub Releases API answer for the newest build of [channel]: the latest release (which skips prereleases) for a
 * release build, the rolling `snapshot` prerelease for a snapshot, nothing for a local build. Each build follows only
 * its own channel; a snapshot and a release are separate apps.
 */
fun releaseUrl(channel: Channel): String? = when (channel) {
    Channel.DEV -> null
    Channel.RELEASE -> "$RELEASES_API/latest"
    Channel.SNAPSHOT -> "$RELEASES_API/tags/snapshot"
}

/** One downloadable file of a published build. */
data class Asset(val name: String, val sha256: String)

/** A published build as its GitHub release describes it. */
data class PublishedBuild(
    val version: String,
    /** The build's commit count; a higher one is newer. */
    val code: Long,
    /** The release's tag, `snapshot` or `vX.Y.Z`. */
    val tag: String,
    /** Files by platform key: `android`, `desktop-linux-x64`, `desktop-macos-arm64`. */
    val assets: Map<String, Asset>,
    /** Whether the release carries [NOTES_NAME]. */
    val hasNotes: Boolean = false,
    /** Where the files are; the release's download folder unless a test release elsewhere says they sit beside it. */
    val downloadBase: String = "$REPOSITORY_URL/releases/download/$tag",
) {
    val pageUrl: String get() = "$REPOSITORY_URL/releases/tag/$tag"

    fun downloadUrl(asset: Asset): String = "$downloadBase/${asset.name}"

    /** Where the build's [NOTES_NAME] is: beside its files, so a release's notes never come from a newer release. */
    val notesUrl: String get() = "$downloadBase/$NOTES_NAME"

    companion object {
        private val SHA256_DIGEST = Regex("sha256:([0-9a-fA-F]{64})")
        private val SAFE_TAG = Regex("snapshot|v\\d+\\.\\d+\\.\\d+")

        /** `Snapshot <label> (build <code>)` or `Aether <label> (build <code>)`, as the workflows title a release. */
        private val TITLE = Regex("""(?:Snapshot|Aether) ([0-9A-Za-z.+-]+) \(build ([1-9][0-9]{0,17})\)""")

        /** The platform key of each file the workflows attach, by the suffix after `aether-<label>-`. */
        private val PLATFORM_FILES = mapOf(
            "android.apk" to "android",
            "desktop-linux-x64.jar" to "desktop-linux-x64",
            "desktop-macos-arm64.jar" to "desktop-macos-arm64",
        )

        /**
         * Reads a GitHub release object. The title carries the label and build code, and only files named for that
         * label count, so while the snapshot is being replaced the title and its files always agree: the workflow
         * uploads the new files, then retitles the release, then deletes the old files. Each file's SHA-256 is the
         * `digest` GitHub computed on upload; a file without one is left out (an unsigned APK never matches, since its
         * name ends in `-unsigned.apk`). Null when the title or tag is not one the workflows write, or the JSON is
         * malformed.
         */
        fun parse(json: String): PublishedBuild? {
            val release = try {
                parseJson(json) as? Map<*, *>
            } catch (_: IllegalArgumentException) {
                null
            }.orEmpty()
            val title = TITLE.matchEntire((release["name"] as? String).orEmpty().trim())
            val code = title?.groupValues?.get(2)?.toLongOrNull()
            val tag = (release["tag_name"] as? String)?.takeIf { SAFE_TAG.matches(it) }
            if (title == null || code == null || tag == null) return null
            val label = title.groupValues[1]
            val files = (release["assets"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            val names = files.mapNotNull { it["name"] as? String }
            return PublishedBuild(label, code, tag, assets(label, files), hasNotes = NOTES_NAME in names)
        }

        private fun assets(label: String, files: List<Map<*, *>>): Map<String, Asset> {
            val prefix = "aether-$label-"
            return files.mapNotNull { file ->
                val name = file["name"] as? String ?: return@mapNotNull null
                if (!name.startsWith(prefix)) return@mapNotNull null
                val key = PLATFORM_FILES[name.removePrefix(prefix)]
                val sha = (file["digest"] as? String)?.let { SHA256_DIGEST.matchEntire(it) }?.groupValues?.get(1)
                if (key != null && sha != null) key to Asset(name, sha.lowercase()) else null
            }.toMap()
        }
    }
}

/** How this build stands against its channel's newest. */
sealed interface UpdateState {
    data object Idle : UpdateState

    data object Checking : UpdateState

    data class UpToDate(val latest: PublishedBuild) : UpdateState

    /** [changes] are what shipped after the running build, from [latest]'s notes; empty when it has none to read. */
    data class Available(val latest: PublishedBuild, val changes: List<Change> = emptyList()) : UpdateState

    /** The channel has nothing published yet (GitHub answers 404 before the first release or mid-replace). */
    data object NothingPublished : UpdateState

    /** The release could not be fetched or read. */
    data object Failed : UpdateState
}

/**
 * Where [runningCode] stands against [latest]; a release and the snapshot of one commit share a code, so only a higher
 * one is newer.
 */
fun compare(runningCode: Long, latest: PublishedBuild): UpdateState =
    if (latest.code > runningCode) UpdateState.Available(latest) else UpdateState.UpToDate(latest)

/**
 * Why a downloaded Android package must not go to the installer, or null when it may. [sameKey] is null when Android
 * could not read either side's signers, and the installer's own check then decides.
 */
fun packageVerdict(
    packageName: String?,
    appPackage: String,
    versionCode: Long,
    installedVersionCode: Long,
    sameKey: Boolean?,
): InstallFailure? =
    when {
        packageName != appPackage -> InstallFailure.NOT_THIS_APP
        sameKey == false -> InstallFailure.DIFFERENT_KEY
        versionCode <= installedVersionCode -> InstallFailure.NOT_NEWER
        else -> null
    }

/** How long to wait before the next check: a day after an answer, an hour after a failure or an empty channel. */
fun nextCheckDelayMillis(state: UpdateState): Long = when (state) {
    is UpdateState.UpToDate, is UpdateState.Available -> DAY_MILLIS
    else -> HOUR_MILLIS
}

private const val HOUR_MILLIS = 60 * 60 * 1000L
private const val DAY_MILLIS = 24 * HOUR_MILLIS

/** Where installing an update stands. */
sealed interface InstallState {
    data object Idle : InstallState

    /** [percent] of the file is in, or null while the server gives no size. */
    data class Downloading(val percent: Int?) : InstallState

    /** With the system installer (Android) or being swapped in before a restart (desktop). */
    data object Installing : InstallState

    data class Failed(val failure: InstallFailure, val detail: String? = null) : InstallState
}

enum class InstallFailure {
    /** The download did not finish. */
    DOWNLOAD,

    /** The file's SHA-256 is not the one GitHub recorded for it. */
    CHECKSUM,

    /** The file is not an Android package for this app. */
    NOT_THIS_APP,

    /** The package is signed with another key, so Android would refuse it over this install. */
    DIFFERENT_KEY,

    /** The package's version code is not above the running one, so Android would refuse it as a downgrade. */
    NOT_NEWER,

    /** The system installer, or the file swap on desktop, refused or failed. */
    INSTALLER,
}

/** How the platform gets an update in: installs it itself, or only points at the download page. */
enum class InstallMode { INSTALL, INSTALL_AND_RESTART, OPEN_PAGE }

/** Checks the build's own channel for a newer build and installs it when asked. */
interface Updater {
    val update: StateFlow<UpdateState>
    val install: StateFlow<InstallState>

    /** What [install] does for [latest] on this platform. */
    fun modeFor(latest: PublishedBuild): InstallMode

    /** Fetches the channel's newest release and returns the answer, also landing in [update]; checks never overlap. */
    suspend fun check(): UpdateState

    /** Installs [latest], or opens its page where this platform cannot install it. */
    fun install(latest: PublishedBuild)

    /** Opens [latest]'s release page in the browser. */
    fun openPage(latest: PublishedBuild)
}

/** This process's updater, or null where updates come another way (an app store, the web) or on a local build. */
internal expect fun createUpdater(): Updater?
