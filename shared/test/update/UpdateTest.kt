package org.meshtastic.aether.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateTest {
    private val apkSha = "a".repeat(64)
    private val jarSha = "B".repeat(64)
    private val label = "0.2.0-SNAPSHOT-abc1234"

    /** An asset of GitHub's release object, trimmed to the fields the check reads plus one it ignores. */
    private fun asset(name: String, sha: String?): String {
        val digest = sha?.let { "\"sha256:$it\"" } ?: "null"
        return """{"name":"$name","size":1,"digest":$digest,"uploader":{"login":"github-actions[bot]"}}"""
    }

    // The shape GitHub's releases API returns for the snapshot.yml snapshot, trimmed.
    private fun release(
        title: String = "Snapshot $label (build 57)",
        tag: String = "snapshot",
        assets: List<String> = listOf(
            asset("aether-$label-android.apk", apkSha),
            asset("aether-$label-desktop-linux-x64.jar", jarSha),
            asset("aether-$label-web.zip", "c".repeat(64)),
        ),
    ) = """
        {"url":"https://api.github.com/repos/meshtastic/meshtastic-aether/releases/1","tag_name":"$tag",
         "name":"$title","prerelease":true,"body":"An unreleased build of `main`.\r\n\n- \u00e6ther","assets":[${assets.joinToString(
        ",",
    )}]}
    """.trimIndent()

    // Regression: pairing a file with another file's digest, or not lowercasing it, fails every install on CHECKSUM.
    @Test
    fun `a release lists each platform file with its own digest`() {
        val build = PublishedBuild.parse(release())!!
        assertEquals(label, build.version)
        assertEquals(57L, build.code)
        assertEquals("snapshot", build.tag)
        assertEquals(Asset("aether-$label-android.apk", apkSha), build.assets["android"])
        assertEquals(Asset("aether-$label-desktop-linux-x64.jar", "b".repeat(64)), build.assets["desktop-linux-x64"])
        assertEquals(setOf("android", "desktop-linux-x64"), build.assets.keys)
        assertEquals(
            "https://github.com/meshtastic/meshtastic-aether/releases/download/snapshot/aether-$label-android.apk",
            build.downloadUrl(build.assets.getValue("android")),
        )
    }

    // Regression: mid-replace the snapshot holds two builds' files;
    // taking the other label's APK installs the wrong build.
    @Test
    fun `only the files named for the title's label count`() {
        val old = "0.2.0-SNAPSHOT-0ld0000"
        val build = PublishedBuild.parse(
            release(
                assets = listOf(
                    asset("aether-$old-android.apk", "d".repeat(64)),
                    asset("aether-$label-android.apk", apkSha),
                ),
            ),
        )!!
        assertEquals(Asset("aether-$label-android.apk", apkSha), build.assets["android"])
        val before = PublishedBuild.parse(release(assets = listOf(asset("aether-$old-android.apk", "d".repeat(64)))))!!
        assertTrue(before.assets.isEmpty())
    }

    // Regression: an unsigned APK listed for Android would fail every install over a signed one.
    @Test
    fun `an unsigned apk is never a platform file`() {
        val build = PublishedBuild.parse(
            release(assets = listOf(asset("aether-$label-android-unsigned.apk", apkSha))),
        )!!
        assertNull(build.assets["android"])
    }

    @Test
    fun `an asset missing the version label prefix is ignored`() {
        val build = PublishedBuild.parse(
            release(assets = listOf(asset("android.apk", apkSha), asset("desktop-linux-x64.jar", jarSha))),
        )!!
        assertTrue(build.assets.isEmpty())
    }

    // Regression: a tag with a slash would point the download anywhere on github.com.
    @Test
    fun `a tag or title the workflows do not write is no build`() {
        assertNull(PublishedBuild.parse(release(tag = "../x")))
        assertNull(PublishedBuild.parse(release(title = "Snapshot $label")))
        assertNull(PublishedBuild.parse(release(title = "Snapshot ../x (build 57)")))
        assertNull(PublishedBuild.parse(release(title = "Snapshot $label (build 0)")))
    }

    // Regression: a truncated or empty answer read as code 0 would never offer an update and never say it failed.
    @Test
    fun `a malformed or empty answer is no build at all`() {
        assertNull(PublishedBuild.parse(""))
        assertNull(PublishedBuild.parse(release().dropLast(5)))
        assertNull(PublishedBuild.parse("[]"))
        assertNull(PublishedBuild.parse("""{"message":"Not Found"}"""))
    }

    @Test
    fun `a file without a sha256 digest drops only that platform`() {
        val build = PublishedBuild.parse(
            release(
                assets = listOf(
                    asset("aether-$label-android.apk", null),
                    asset("aether-$label-desktop-linux-x64.jar", jarSha),
                    """{"name":"aether-$label-desktop-macos-arm64.jar","digest":"sha512:${"e".repeat(64)}"}""",
                ),
            ),
        )!!
        assertEquals(setOf("desktop-linux-x64"), build.assets.keys)
    }

    // Regression: notes fetched for a release that has none cost a 404 on every check.
    @Test
    fun `a release says whether it carries notes`() {
        assertFalse(PublishedBuild.parse(release())!!.hasNotes)
        assertTrue(PublishedBuild.parse(release(assets = listOf(asset(NOTES_NAME, apkSha))))!!.hasNotes)
    }

    // A release build follows releases/latest, which skips prereleases; a snapshot follows its own tag;
    // a local build none.
    @Test
    fun `each channel reads its own release and a local build none`() {
        assertEquals(
            "https://api.github.com/repos/meshtastic/meshtastic-aether/releases/latest",
            releaseUrl(Channel.RELEASE),
        )
        assertEquals(
            "https://api.github.com/repos/meshtastic/meshtastic-aether/releases/tags/snapshot",
            releaseUrl(Channel.SNAPSHOT),
        )
        assertNull(releaseUrl(Channel.DEV))
    }

    // A dispatch rebuilds a commit under the same code; offering it again is a pointless reinstall.
    @Test
    fun `the same code is up to date and only a higher one is offered`() {
        val build = PublishedBuild.parse(release())!!
        assertIs<UpdateState.UpToDate>(compare(57, build))
        assertIs<UpdateState.UpToDate>(compare(58, build))
        assertIs<UpdateState.Available>(compare(56, build))
    }

    // Regression: checking the version before the key would send a newer package signed by someone else
    // to the installer.
    @Test
    fun `a newer package signed with another key is refused for its key`() {
        val app = "org.meshtastic.aether"
        assertEquals(
            InstallFailure.DIFFERENT_KEY,
            packageVerdict(app, app, versionCode = 60, installedVersionCode = 57, sameKey = false),
        )
        assertEquals(InstallFailure.NOT_THIS_APP, packageVerdict("com.example", app, 60, 57, sameKey = true))
        assertEquals(InstallFailure.NOT_NEWER, packageVerdict(app, app, 57, 57, sameKey = true))
        assertNull(packageVerdict(app, app, 58, 57, sameKey = true))
        assertNull(packageVerdict(app, app, 58, 57, sameKey = null))
    }

    // Regression: a release APK handed to a snapshot install would replace nothing and leave two apps confused.
    @Test
    fun `a release package is not the snapshot app`() {
        val snapshot = "org.meshtastic.aether.snapshot"
        assertEquals(
            InstallFailure.NOT_THIS_APP,
            packageVerdict("org.meshtastic.aether", snapshot, 60, 57, sameKey = true),
        )
    }
}
