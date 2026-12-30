package org.hearthlane.updater

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Release parser tests. Robolectric supplies the real org.json implementation
 * used by the production parser.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GithubReleaseParserTest {

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun releaseJson(
        tag: String = "v0.3.1",
        assetName: String = "Hearthlane-0.3.1.apk",
        downloadUrl: String = "https://github.com/usehearthlane/hearthlane/releases/download/$tag/$assetName",
        digest: String = "sha256:" + "a".repeat(64),
        draft: Boolean = false,
        prerelease: Boolean = false,
        state: String = "uploaded",
    ): String {
        val digestField = if (digest.isEmpty()) "" else ""","digest":"$digest""""
        return """
            {
              "tag_name":"$tag",
              "draft":$draft,
              "prerelease":$prerelease,
              "assets":[
                {"name":"$assetName","browser_download_url":"$downloadUrl","state":"$state"$digestField}
              ]
            }
        """.trimIndent()
    }

    @Test
    fun `accepts a newer stable official APK asset`() {
        val json = releaseJson()
        val release = GithubReleaseParser.parseLatestStable(json, "0.3.0")
        assertEquals("v0.3.1", release?.tagName)
        assertEquals("0.3.1", release?.versionName)
        assertEquals(
            "https://github.com/usehearthlane/hearthlane/releases/download/v0.3.1/Hearthlane-0.3.1.apk",
            release?.downloadUrl,
        )
        assertEquals("a".repeat(64), release?.sha256)
        assertEquals(
            "https://github.com/usehearthlane/hearthlane/releases/tag/v0.3.1",
            release?.releaseUrl,
        )
    }

    @Test
    fun `accepts an asset without a digest`() {
        val release = GithubReleaseParser.parseLatestStable(releaseJson(digest = ""), "0.3.0")
        assertEquals("0.3.1", release?.versionName)
        assertEquals(null, release?.sha256)
    }

    @Test
    fun `rejects same or older release`() {
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(tag = "v0.3.0", assetName = "Hearthlane-0.3.0.apk", downloadUrl = "https://github.com/usehearthlane/hearthlane/releases/download/v0.3.0/Hearthlane-0.3.0.apk"), "0.3.0"))
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(tag = "v0.2.9", assetName = "Hearthlane-0.2.9.apk", downloadUrl = "https://github.com/usehearthlane/hearthlane/releases/download/v0.2.9/Hearthlane-0.2.9.apk"), "0.3.0"))
    }

    @Test
    fun `rejects drafts prereleases and non stable tags`() {
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(draft = true), "0.3.0"))
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(prerelease = true), "0.3.0"))
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(tag = "v0.4.0-uat", assetName = "Hearthlane-0.4.0-uat.apk", downloadUrl = "https://github.com/usehearthlane/hearthlane/releases/download/v0.4.0-uat/Hearthlane-0.4.0-uat.apk"), "0.3.0"))
    }

    @Test
    fun `rejects non official download URLs and asset names`() {
        assertEquals(
            null,
            GithubReleaseParser.parseLatestStable(
                releaseJson(downloadUrl = "https://evil.example/Hearthlane-0.3.1.apk"),
                "0.3.0",
            ),
        )
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(assetName = "Hearthlane-0.3.1-unsigned.apk"), "0.3.0"))
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(state = "starter"), "0.3.0"))
    }

    @Test
    fun `rejects malformed or non sha256 digests`() {
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(digest = "md5:abc"), "0.3.0"))
        assertEquals(null, GithubReleaseParser.parseLatestStable(releaseJson(digest = "sha256:not-hex"), "0.3.0"))
    }
}

class ApkVerifierTest {

    @Test
    fun `accepts newer matching package signer and version code`() {
        val verifier = verifier(metadata = ApkMetadata("org.hearthlane", 9, setOf("cert-a")))
        val verified = verifier.verify(File("unused.apk"))
        assertEquals("org.hearthlane", verified.packageName)
        assertEquals(9L, verified.versionCode)
    }

    @Test
    fun `rejects wrong package`() {
        assertFails(verifier(metadata = ApkMetadata("org.hearthlane.uat", 9, setOf("cert-a"))))
    }

    @Test
    fun `rejects equal or lower version code`() {
        assertFails(verifier(metadata = ApkMetadata("org.hearthlane", 8, setOf("cert-a"))))
        assertFails(verifier(metadata = ApkMetadata("org.hearthlane", 7, setOf("cert-a"))))
    }

    @Test
    fun `rejects different or missing signing identity`() {
        assertFails(verifier(metadata = ApkMetadata("org.hearthlane", 9, setOf("cert-b"))))
        assertFails(verifier(metadata = ApkMetadata("org.hearthlane", 9, emptySet())))
        assertFails(verifier(metadata = ApkMetadata("org.hearthlane", 9, setOf("cert-a")), installed = emptySet()))
    }

    @Test
    fun `rejects unreadable archive`() {
        assertFails(verifier(metadata = null))
    }

    private fun verifier(
        metadata: ApkMetadata?,
        installed: Set<String> = setOf("cert-a"),
        installedVersionCode: Long = 8,
    ) = ApkVerifier(
        expectedPackage = "org.hearthlane",
        installedVersionCode = installedVersionCode,
        installedSigners = { installed },
        metadataReader = { metadata },
    )

    private fun assertFails(verifier: ApkVerifier) {
        var thrown = false
        try {
            verifier.verify(File("unused.apk"))
        } catch (e: UpdateException) {
            thrown = true
        }
        assertTrue("expected UpdateException", thrown)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeHttp(
        var json: String? = null,
        var bytes: ByteArray = byteArrayOf(1, 2, 3),
        var failFetch: Boolean = false,
        var failDownload: Boolean = false,
    ) : UpdateHttpClient {
        val fetchedUrls = mutableListOf<String>()
        val downloads = mutableListOf<Pair<String, File>>()

        override fun fetchText(url: String): String {
            fetchedUrls += url
            if (failFetch) throw IOException("offline")
            return json ?: error("no fixture")
        }

        override fun download(url: String, destination: File) {
            downloads += url to destination
            if (failDownload) throw IOException("download failed")
            destination.parentFile?.mkdirs()
            destination.writeBytes(bytes)
        }
    }

    private class FakeInstaller(
        var permission: Boolean = true,
        var openSettingsResult: Boolean = true,
        var failInstall: Boolean = false,
    ) : UpdateInstaller {
        val installRequests = mutableListOf<Pair<File, Boolean>>()
        val abandoned = mutableListOf<Int>()
        var openSettingsCalls = 0
        var nextSessionId = 42

        override fun canRequestPackageInstalls(): Boolean = permission

        override fun openInstallPermissionSettings(): Boolean {
            openSettingsCalls++
            return openSettingsResult
        }

        override fun install(
            apkFile: File,
            requireUserAction: Boolean,
            onSessionCreated: (Int) -> Unit,
        ): Int {
            installRequests += apkFile to requireUserAction
            if (failInstall) {
                // Simulate a commit failure after the session was created.
                onSessionCreated(nextSessionId)
                throw IOException("installer failed")
            }
            onSessionCreated(nextSessionId)
            return nextSessionId
        }

        override fun abandon(sessionId: Int) {
            abandoned += sessionId
        }
    }

    private data class Harness(
        val controller: UpdateController,
        val http: FakeHttp,
        val installer: FakeInstaller,
        val results: MutableSharedFlow<InstallResult>,
        val updatesDir: File,
    )

    private fun TestScope.harness(
        enabled: Boolean = true,
        autoUpdates: Boolean = false,
        permission: Boolean = true,
        openSettingsResult: Boolean = true,
        failInstall: Boolean = false,
        failFetch: Boolean = false,
        failDownload: Boolean = false,
        bytes: ByteArray = byteArrayOf(1, 2, 3),
        metadata: ApkMetadata? = ApkMetadata("org.hearthlane", 9, setOf("cert-a")),
        release: UpdateRelease = UpdateRelease(
            tagName = "v0.3.1",
            versionName = "0.3.1",
            downloadUrl = "https://github.com/usehearthlane/hearthlane/releases/download/v0.3.1/Hearthlane-0.3.1.apk",
            sha256 = UpdateCrypto.sha256Hex(bytes),
            releaseUrl = "https://github.com/usehearthlane/hearthlane/releases/tag/v0.3.1",
        ),
        json: String = releaseJson(release, bytes),
    ): Harness {
        val updatesDir = File(tempFolder.root, "updates")
        val http = FakeHttp(json = json, bytes = bytes, failFetch = failFetch, failDownload = failDownload)
        val installer = FakeInstaller(
            permission = permission,
            openSettingsResult = openSettingsResult,
            failInstall = failInstall,
        )
        val results = MutableSharedFlow<InstallResult>(extraBufferCapacity = 8)
        val verifier = ApkVerifier(
            expectedPackage = "org.hearthlane",
            installedVersionCode = 8,
            installedSigners = { setOf("cert-a") },
            metadataReader = { metadata },
        )
        val controller = UpdateController(
            scope = backgroundScope,
            enabled = enabled,
            currentVersionName = "0.3.0",
            updatesDir = updatesDir,
            http = http,
            verifier = verifier,
            installer = installer,
            automaticUpdatesEnabled = { autoUpdates },
            installResults = results,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        return Harness(controller, http, installer, results, updatesDir)
    }

    private fun releaseJson(release: UpdateRelease, bytes: ByteArray): String = """
        {
          "tag_name":"${release.tagName}",
          "draft":false,
          "prerelease":false,
          "assets":[
            {
              "name":"Hearthlane-${release.versionName}.apk",
              "browser_download_url":"${release.downloadUrl}",
              "state":"uploaded",
              "digest":"sha256:${release.sha256 ?: UpdateCrypto.sha256Hex(bytes)}"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `check on app open is once per session and prompts once`() = runTest {
        val h = harness()
        h.controller.checkOnAppOpen()
        h.controller.checkOnAppOpen()
        runCurrent()

        assertEquals(1, h.http.fetchedUrls.size)
        assertTrue(h.controller.state.value is UpdateState.Available)

        h.controller.dismiss()
        assertEquals(UpdateState.Idle, h.controller.state.value)
        h.controller.checkOnAppOpen()
        runCurrent()
        assertEquals(1, h.http.fetchedUrls.size)
        assertEquals(UpdateState.Idle, h.controller.state.value)
    }

    @Test
    fun `disabled controller never checks or prompts`() = runTest {
        val h = harness(enabled = false)
        h.controller.checkOnAppOpen()
        runCurrent()
        assertTrue(h.http.fetchedUrls.isEmpty())
        assertEquals(UpdateState.Idle, h.controller.state.value)
    }

    @Test
    fun `manual install requires confirmation and handles pending then success`() = runTest {
        val h = harness(autoUpdates = false)
        h.controller.checkOnAppOpen()
        runCurrent()
        assertTrue(h.controller.state.value is UpdateState.Available)

        h.controller.downloadAndInstall()
        runCurrent()
        assertEquals(1, h.installer.installRequests.size)
        assertTrue("manual install must request user action", h.installer.installRequests.single().second)
        assertTrue(h.controller.state.value is UpdateState.AwaitingConfirmation)
        assertTrue("temp APK is cleaned after commit", h.updatesDir.listFiles().orEmpty().isEmpty())

        h.results.emit(InstallResult.PendingUserAction(42))
        runCurrent()
        assertTrue(h.controller.state.value is UpdateState.AwaitingConfirmation)

        h.results.emit(InstallResult.Success(42))
        runCurrent()
        assertTrue(h.controller.state.value is UpdateState.Installed)
        h.controller.release()
    }

    @Test
    fun `automatic opt-in starts install without prompt and requests no user action`() = runTest {
        val h = harness(autoUpdates = true)
        h.controller.checkOnAppOpen()
        runCurrent()

        assertEquals(1, h.installer.installRequests.size)
        assertFalse("automatic install requests USER_ACTION_NOT_REQUIRED", h.installer.installRequests.single().second)
        assertTrue(h.controller.state.value is UpdateState.AwaitingConfirmation)
        assertTrue("automatic update did not show a prompt", h.controller.state.value !is UpdateState.Available)
        h.controller.release()
    }

    @Test
    fun `missing permission opens settings and resumes install once`() = runTest {
        val h = harness(permission = false)
        h.controller.checkOnAppOpen()
        runCurrent()
        h.controller.downloadAndInstall()
        runCurrent()

        assertTrue(h.controller.state.value is UpdateState.NeedsInstallPermission)
        assertTrue(h.installer.installRequests.isEmpty())

        h.controller.openInstallPermissionSettings()
        assertEquals(1, h.installer.openSettingsCalls)

        h.controller.onAppResumed()
        runCurrent()
        assertTrue("still no permission", h.installer.installRequests.isEmpty())

        h.installer.permission = true
        h.controller.onAppResumed()
        runCurrent()
        assertEquals(1, h.installer.installRequests.size)
        assertTrue(h.installer.installRequests.single().second)

        // Repeated resumes cannot create a duplicate install.
        h.controller.onAppResumed()
        runCurrent()
        assertEquals(1, h.installer.installRequests.size)
        h.controller.release()
    }

    @Test
    fun `download failure cleans temp files and reports failure`() = runTest {
        val h = harness(failDownload = true)
        h.controller.checkOnAppOpen()
        runCurrent()
        h.controller.downloadAndInstall()
        runCurrent()

        assertTrue(h.controller.state.value is UpdateState.Failed)
        assertTrue(h.installer.installRequests.isEmpty())
        assertTrue(h.updatesDir.listFiles().orEmpty().isEmpty())
        h.controller.release()
    }

    @Test
    fun `digest mismatch rejects before verification or installer`() = runTest {
        val bytes = byteArrayOf(1, 2, 3)
        val release = UpdateRelease(
            tagName = "v0.3.1",
            versionName = "0.3.1",
            downloadUrl = "https://github.com/usehearthlane/hearthlane/releases/download/v0.3.1/Hearthlane-0.3.1.apk",
            sha256 = "0".repeat(64),
            releaseUrl = "https://github.com/usehearthlane/hearthlane/releases/tag/v0.3.1",
        )
        val h = harness(release = release, bytes = bytes)
        h.controller.checkOnAppOpen()
        runCurrent()
        h.controller.downloadAndInstall()
        runCurrent()

        assertTrue(h.controller.state.value is UpdateState.Failed)
        assertTrue(h.installer.installRequests.isEmpty())
        assertTrue(h.updatesDir.listFiles().orEmpty().isEmpty())
        h.controller.release()
    }

    @Test
    fun `apk verification failure rejects before installer and cleans up`() = runTest {
        val h = harness(metadata = ApkMetadata("org.hearthlane", 8, setOf("cert-a")))
        h.controller.checkOnAppOpen()
        runCurrent()
        h.controller.downloadAndInstall()
        runCurrent()

        assertTrue(h.controller.state.value is UpdateState.Failed)
        assertTrue(h.installer.installRequests.isEmpty())
        assertTrue(h.updatesDir.listFiles().orEmpty().isEmpty())
        h.controller.release()
    }

    @Test
    fun `installer session failure abandons cleans and reports failure`() = runTest {
        val h = harness(failInstall = true)
        h.controller.checkOnAppOpen()
        runCurrent()
        h.controller.downloadAndInstall()
        runCurrent()

        assertTrue(h.controller.state.value is UpdateState.Failed)
        assertTrue(h.installer.abandoned.isNotEmpty())
        assertTrue(h.updatesDir.listFiles().orEmpty().isEmpty())
        h.controller.release()
    }

    @Test
    fun `pending user action and failure statuses are exposed safely`() = runTest {
        val h = harness(autoUpdates = true)
        h.controller.checkOnAppOpen()
        runCurrent()
        h.results.emit(InstallResult.PendingUserAction(42))
        runCurrent()
        assertTrue(h.controller.state.value is UpdateState.AwaitingConfirmation)

        h.results.emit(InstallResult.Failure(42, "Update cancelled."))
        runCurrent()
        val state = h.controller.state.value
        assertTrue(state is UpdateState.Failed)
        assertEquals("Update cancelled.", (state as UpdateState.Failed).message)
        assertTrue(h.installer.abandoned.contains(42))
        h.controller.release()
    }

    @Test
    fun `permission settings failure reports failure and cleans pending file`() = runTest {
        val h = harness(permission = false, openSettingsResult = false)
        h.controller.checkOnAppOpen()
        runCurrent()
        h.controller.downloadAndInstall()
        runCurrent()
        h.controller.openInstallPermissionSettings()
        runCurrent()

        assertTrue(h.controller.state.value is UpdateState.Failed)
        assertTrue(h.updatesDir.listFiles().orEmpty().isEmpty())
        h.controller.release()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateInstallReceiverTest {

    @Test
    fun `pending user action launches system confirmation and publishes pending status`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val collected = mutableListOf<InstallResult>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            UpdateInstallEvents.results.collect { collected += it }
        }
        val confirmation = Intent("org.hearthlane.test.CONFIRM")
        val broadcast = Intent(UpdateInstallProtocol.ACTION_INSTALL_RESULT)
            .putExtra(UpdateInstallProtocol.EXTRA_SESSION_ID, 7)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra("android.content.pm.extra.INTENT", confirmation)

        UpdateInstallReceiver().onReceive(context, broadcast)
        runCurrent()

        val started = shadowOf(context).nextStartedActivity
        assertEquals("org.hearthlane.test.CONFIRM", started?.action)
        assertTrue(
            "system confirmation must be launched in a new task",
            ((started?.flags ?: 0) and Intent.FLAG_ACTIVITY_NEW_TASK) != 0,
        )
        assertEquals(listOf<InstallResult>(InstallResult.PendingUserAction(7)), collected)
        job.cancel()
    }

    @Test
    fun `success status is published and mapped without launching an activity`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val collected = mutableListOf<InstallResult>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            UpdateInstallEvents.results.collect { collected += it }
        }
        val broadcast = Intent(UpdateInstallProtocol.ACTION_INSTALL_RESULT)
            .putExtra(UpdateInstallProtocol.EXTRA_SESSION_ID, 9)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)

        UpdateInstallReceiver().onReceive(context, broadcast)
        runCurrent()

        assertEquals(listOf<InstallResult>(InstallResult.Success(9)), collected)
        assertEquals(null, shadowOf(context).nextStartedActivity)
        job.cancel()
    }

    @Test
    fun `failure statuses map to user safe messages`() {
        assertEquals(
            UpdateInstallReceiverMessage.cancelled,
            (InstallResult.fromStatus(1, PackageInstaller.STATUS_FAILURE_ABORTED) as InstallResult.Failure).message,
        )
        assertEquals(
            UpdateInstallReceiverMessage.blocked,
            (InstallResult.fromStatus(1, PackageInstaller.STATUS_FAILURE_BLOCKED) as InstallResult.Failure).message,
        )
        assertEquals(
            UpdateInstallReceiverMessage.invalid,
            (InstallResult.fromStatus(1, PackageInstaller.STATUS_FAILURE_INVALID) as InstallResult.Failure).message,
        )
    }

    private object UpdateInstallReceiverMessage {
        const val cancelled = "Update cancelled."
        const val blocked = "Update blocked by the system."
        const val invalid = "Update package is invalid."
    }
}
