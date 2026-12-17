package org.meshtastic.aether.update

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DesktopUpdateTest {
    private val dir: File = Files.createTempDirectory("aether-update").toFile()
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @AfterTest
    fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun serve(path: String, status: Int, body: ByteArray, declaredLength: Long = body.size.toLong()) {
        server.createContext(path) { exchange ->
            exchange.sendResponseHeaders(status, if (body.isEmpty()) -1 else declaredLength)
            if (body.isNotEmpty()) {
                val _ = runCatching { exchange.responseBody.use { it.write(body) } }
            }
            exchange.close()
        }
    }

    // Regression: `./kotlin run` has a class path of many entries; taking the first would overwrite a library jar.
    @Test
    fun `only a lone executable jar in a writable folder is replaced in place`() {
        val jar = File(dir, "aether.jar").apply { writeText("x") }
        val lib = File(dir, "lib.jar").apply { writeText("x") }
        assertEquals(jar.absoluteFile, replaceableJar(jar.path, ":") { true })
        assertNull(replaceableJar("${jar.path}:${lib.path}", ":") { true })
        assertNull(replaceableJar(dir.path, ":") { true })
        assertNull(replaceableJar(jar.path, ":") { false })
    }

    // Regression: swapping the jar inside a deb, dmg or msi install breaks the package and, on macOS, its signature.
    @Test
    fun `an app installed from a package is never replaced in place`() {
        val jar = File(dir, "aether.jar").apply { writeText("x") }
        assertNull(replaceableJar(jar.path, ":", installed = true) { true })
    }

    // Regression: the restarted app would read the pid after the flag as a launch argument.
    @Test
    fun `the restart flag and its pid are stripped and the rest kept in order`() {
        val args = arrayOf("--tcp", "mesh.local", AFTER_UPDATE_FLAG, "999999999", "--fullscreen")
        assertEquals(listOf("--tcp", "mesh.local", "--fullscreen"), DesktopLaunch.afterUpdate(args))
        assertEquals(listOf("--demo"), DesktopLaunch.afterUpdate(arrayOf("--demo")))
    }

    // Regression: an Intel Mac or Linux on arm handed the arm64 or x64 jar would not start after the swap.
    @Test
    fun `each OS and CPU gets its own jar and the rest get none`() {
        assertEquals("desktop-linux-x64", desktopAssetKey("Linux", "amd64"))
        assertEquals("desktop-macos-arm64", desktopAssetKey("Mac OS X", "aarch64"))
        assertNull(desktopAssetKey("Mac OS X", "x86_64"))
        assertNull(desktopAssetKey("Linux", "aarch64"))
        assertNull(desktopAssetKey("Windows 11", "amd64"))
    }

    // The digest is the SHA-256 test vector for "abc" (FIPS 180-2, appendix B.1).
    @Test
    fun `a download returns the SHA-256 of what arrived`() = runBlocking {
        serve("/abc", 200, "abc".encodeToByteArray())
        server.start()
        val sha = HttpUpdater.download("$base/abc", File(dir, "f")) {}
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha)
    }

    private class TestUpdater(url: String, code: Long, besideRelease: Boolean = false) :
        HttpUpdater(
            url,
            code,
            assetsBesideRelease = besideRelease,
            // Notes come from the local server, never GitHub: the test server answers 404 for any it does not serve.
            notesUrlOf = { "${url.substringBeforeLast('/')}/$NOTES_NAME" },
        ) {
        override fun modeFor(latest: PublishedBuild) = InstallMode.OPEN_PAGE
        override fun assetFor(latest: PublishedBuild): Asset? = null
        override fun downloadTarget(asset: Asset) = error("unused")
        override suspend fun installFile(file: File, latest: PublishedBuild): InstallState? = null
        override fun browse(url: String) = Unit
    }

    private fun answer(updater: Updater): UpdateState = runBlocking {
        withTimeout(10_000) { updater.check() }.also { assertEquals(it, updater.update.value) }
    }

    /** A GitHub release object as the workflows title it, carrying the notes file when [notes] is set. */
    private fun releaseBody(version: String, code: Int, tag: String, notes: Boolean = false): ByteArray {
        val assets = if (notes) """{"name":"$NOTES_NAME","digest":"sha256:${"c".repeat(64)}"}""" else ""
        return """{"tag_name":"$tag","name":"Aether $version (build $code)","assets":[$assets]}""".encodeToByteArray()
    }

    // Regression: GitHub's 404 before the first release would show as a failure on every device.
    @Test
    fun `a missing release means nothing is published and a served one is compared`() {
        serve("/missing", 404, ByteArray(0))
        serve("/release", 200, releaseBody("0.2.0", 60, "v0.2.0"))
        server.start()
        assertEquals(UpdateState.NothingPublished, answer(TestUpdater("$base/missing", 57)))
        val available = assertIs<UpdateState.Available>(answer(TestUpdater("$base/release", 57)))
        assertEquals(60L, available.latest.code)
        assertIs<UpdateState.UpToDate>(answer(TestUpdater("$base/release", 60)))
    }

    // Regression: GitHub's rate limit answers 403; read as "nothing published" it would hide a real outage.
    @Test
    fun `a refused API request is a failed check`() {
        serve("/limited", 403, "{}".encodeToByteArray())
        server.start()
        assertEquals(UpdateState.Failed, answer(TestUpdater("$base/limited", 57)))
    }

    // Regression: notes for the running build's own changes or for a build newer than the offered one,
    // or a notes failure that failed the check, all mislead.
    @Test
    fun `an offered build carries the changes after the running one and missing notes cost only the list`() {
        serve("/with/release.json", 200, releaseBody("0.2.0", 60, "v0.2.0", notes = true))
        serve(
            "/with/update-notes.tsv",
            200,
            listOf("61\tadded\tNot in the offered build.", "60\tadded\tNew.", "58\tfixed\tInstalled already.")
                .joinToString("\n", postfix = "\n")
                .encodeToByteArray(),
        )
        serve("/without/release.json", 200, releaseBody("0.2.0", 60, "v0.2.0", notes = true))
        serve("/without/update-notes.tsv", 404, ByteArray(0))
        server.start()
        val with =
            assertIs<UpdateState.Available>(answer(TestUpdater("$base/with/release.json", 58, besideRelease = true)))
        assertEquals(listOf(Change(60, ChangeSection.ADDED, "New.")), with.changes)
        val without =
            assertIs<UpdateState.Available>(answer(TestUpdater("$base/without/release.json", 58, besideRelease = true)))
        assertEquals(emptyList(), without.changes)
    }

    // Regression: fetching notes a release does not list costs a request and a 404 on every check.
    @Test
    fun `notes a release does not list are never fetched`() {
        var asked = 0
        server.createContext("/bare/update-notes.tsv") { exchange ->
            asked++
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        serve("/bare/release.json", 200, releaseBody("0.2.0", 60, "v0.2.0"))
        server.start()
        assertIs<UpdateState.Available>(answer(TestUpdater("$base/bare/release.json", 58, besideRelease = true)))
        assertEquals(0, asked)
    }
}
