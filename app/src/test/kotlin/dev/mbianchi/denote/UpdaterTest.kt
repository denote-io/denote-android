package dev.mbianchi.denote

import dev.mbianchi.denote.update.ApkInstaller
import dev.mbianchi.denote.update.ReleaseSource
import dev.mbianchi.denote.update.UpdateMemory
import dev.mbianchi.denote.update.Updater
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class UpdaterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val downloads = "https://example.test/releases/"
    private val apk = "synthetic apk".repeat(10_000).encodeToByteArray()

    private inner class Source(var feed: String) : ReleaseSource {
        var body = apk
        override fun latest() = feed.ifEmpty { throw IOException("offline") }
        var opened = 0
        override fun open(url: String): InputStream = body.inputStream().also { opened++ }
    }

    private class Installer(override var allowed: Boolean = true, override val silent: Boolean = true) : ApkInstaller {
        var installed: ByteArray? = null
        override suspend fun install(size: Long, write: suspend (OutputStream) -> Unit) {
            val output = ByteArrayOutputStream()
            write(output)
            installed = output.toByteArray()
        }
    }

    private class Memory(override var skippedVersion: String? = null) : UpdateMemory

    private fun feed(
        tag: String = "v0.2.0",
        size: Int = apk.size,
        digest: String? = "sha256:" + MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) },
        url: String = "${downloads}v0.2.0/denote.apk",
        prerelease: Boolean = false,
    ) = """{"tag_name":"$tag","draft":false,"prerelease":$prerelease,"assets":[
        {"name":"denote.apk","size":$size,"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"$url"},
        {"name":"SHA256SUMS","size":9,"browser_download_url":"${downloads}v0.2.0/SHA256SUMS"}]}"""

    private val source = Source(feed())
    private val installer = Installer()
    private val memory = Memory()

    private fun TestScope.updater(installed: String = "0.1.9", installer: ApkInstaller = this@UpdaterTest.installer) =
        Updater(installed, downloads, source, installer, memory, folder.root, UnconfinedTestDispatcher(testScheduler))

    @Test
    fun aNewerVersionIsFoundAndInstalled() = runTest {
        val updater = updater()
        assertTrue(updater.check())
        assertEquals("0.2.0", updater.state.value.available?.version)
        assertTrue(updater.installsItself)

        updater.install()
        assertArrayEquals(apk, installer.installed)
        assertNull(updater.state.value.error)
    }

    @Test
    fun theSameOlderAndUnfinishedVersionsAreIgnored() = runTest {
        for ((installed, feed) in listOf(
            "0.2.0" to feed(),
            "0.10.0" to feed(tag = "v0.9.9"),
            "0.1.0" to feed(prerelease = true),
            "0.1.0" to feed(tag = "nightly"),
        )) {
            source.feed = feed
            val updater = updater(installed)
            assertTrue(updater.check())
            assertNull("$installed with $feed", updater.state.value.available)
        }
    }

    @Test
    fun aReleaseThatCannotBeVerifiedIsNotOffered() = runTest {
        for (feed in listOf(
            feed(digest = null),
            feed(digest = "md5:abc"),
            feed(url = "https://elsewhere.test/denote.apk"),
            feed(size = 0),
            "not json",
            "",
        )) {
            source.feed = feed
            val updater = updater()
            assertFalse(feed, updater.check())
            assertNull(updater.state.value.available)
        }
    }

    @Test
    fun aDownloadedUpdateInstallsWithoutDownloadingAgain() = runTest {
        val updater = updater()
        assertFalse(updater.fetch())
        updater.check()
        assertTrue(updater.fetch())
        assertTrue(updater.fetch())
        assertTrue(updater.state.value.downloaded)
        updater.check()
        assertTrue(updater.state.value.downloaded)

        updater.install()
        assertArrayEquals(apk, installer.installed)
        assertEquals(1, source.opened)
    }

    @Test
    fun aDamagedDownloadIsNotKept() = runTest {
        source.body = apk.copyOf().also { it[5] = 0 }
        val updater = updater()
        updater.check()
        assertFalse(updater.fetch())
        assertFalse(updater.state.value.downloaded)
        assertEquals(0, folder.root.listFiles()!!.size)
    }

    @Test
    fun aFileChangedAfterTheDownloadIsNotInstalled() = runTest {
        val updater = updater()
        updater.check()
        updater.fetch()
        folder.root.listFiles()!!.single().writeBytes(apk.copyOf().also { it[5] = 0 })
        updater.install()
        assertArrayEquals(apk, installer.installed)
        assertEquals(2, source.opened)
    }

    @Test
    fun aDamagedDownloadIsNotInstalled() = runTest {
        for (body in listOf(apk.copyOf(apk.size - 1), apk + 1, apk.copyOf().also { it[5] = 0 })) {
            source.body = body
            val updater = updater()
            updater.check()
            updater.install()

            assertNull(installer.installed)
            assertEquals("The update failed: the download is damaged", updater.state.value.error)
            assertFalse(updater.state.value.installing)
        }
    }

    @Test
    fun nothingInstallsItselfWithoutPermissionOrOnOldAndroid() = runTest {
        for (installer in listOf(Installer(allowed = false), Installer(silent = false))) {
            val updater = updater(installer = installer)
            updater.check()
            assertFalse(updater.installsItself)
        }
    }

    @Test
    fun aVersionAndroidWantsConfirmedWaitsForTheUserButTheNextOneDoesNot() = runTest {
        val updater = updater()
        updater.check()
        updater.waitForUser()
        assertFalse(updater.installsItself)
        assertEquals("0.2.0", updater.state.value.available?.version)

        source.feed = feed(tag = "v0.2.1")
        updater.check()
        assertTrue(updater.installsItself)
    }
}
