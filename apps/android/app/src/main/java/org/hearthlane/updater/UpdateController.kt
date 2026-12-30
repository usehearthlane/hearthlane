package org.hearthlane.updater

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hearthlane.BuildConfig
import java.io.File

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: UpdateRelease) : UpdateState
    data class NeedsInstallPermission(val release: UpdateRelease) : UpdateState
    data class Downloading(val release: UpdateRelease) : UpdateState
    data class Installing(val release: UpdateRelease) : UpdateState
    data class AwaitingConfirmation(val release: UpdateRelease) : UpdateState
    data class Installed(val release: UpdateRelease) : UpdateState
    data class Failed(val message: String, val release: UpdateRelease?) : UpdateState
}

/**
 * Coordinates the Android PROD self-update experience:
 *
 * - a nonblocking, once-per-session check on app opening;
 * - one update prompt per session (unless automatic updates are explicitly
 *   enabled in Settings, in which case download/install starts automatically);
 * - download and verification of the official GitHub release asset;
 * - permission/settings handoff and PackageInstaller's system confirmation;
 * - safe cleanup and a guard against concurrent/duplicate installs.
 *
 * UAT constructs this with [enabled] = false, so it never checks, prompts, or
 * touches installer APIs.
 */
internal class UpdateController(
    private val scope: CoroutineScope,
    private val enabled: Boolean,
    private val currentVersionName: String,
    private val updatesDir: File,
    private val http: UpdateHttpClient,
    private val verifier: ApkVerifier,
    private val installer: UpdateInstaller,
    private val automaticUpdatesEnabled: () -> Boolean,
    private val installResults: Flow<InstallResult> = UpdateInstallEvents.results,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val lock = Any()
    private var checkStarted = false
    private var promptDismissed = false
    private var busy = false
    private var activeRelease: UpdateRelease? = null
    private var pendingFile: File? = null
    private var pendingRequireUserAction = true

    @Volatile
    private var activeSessionId: Int? = null

    private var checkJob: Job? = null
    private var workJob: Job? = null
    private var resultsJob: Job? = null

    init {
        resultsJob = scope.launch {
            installResults.collect { onInstallResult(it) }
        }
    }

    /** Starts the nonblocking latest-stable-release check once per session. */
    fun checkOnAppOpen() {
        if (!enabled) return
        synchronized(lock) {
            if (checkStarted) return
            checkStarted = true
        }
        checkJob = scope.launch {
            val release = try {
                withContext(ioDispatcher) { fetchLatestRelease() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Background checks are best-effort and must never interrupt app use.
                null
            }
            if (release == null) {
                _state.value = UpdateState.UpToDate
            } else {
                onReleaseFound(release)
            }
        }
    }

    /** User accepted the update prompt (manual install requires confirmation). */
    fun downloadAndInstall() {
        val release = (state.value as? UpdateState.Available)?.release ?: return
        startInstall(release, requireUserAction = true)
    }

    /**
     * Opens the system's "install unknown apps" screen for this app. On return,
     * [onAppResumed] continues the pending install if the permission was granted.
     */
    fun openInstallPermissionSettings() {
        val current = state.value as? UpdateState.NeedsInstallPermission ?: return
        if (!installer.openInstallPermissionSettings()) {
            failAndReset("Could not open the update permission settings.", current.release)
        }
    }

    /** Called on foreground resume to continue after the permission settings screen. */
    fun onAppResumed() {
        if (!enabled) return
        val current = state.value as? UpdateState.NeedsInstallPermission ?: return
        if (!installer.canRequestPackageInstalls()) return
        val file: File
        val requireUserAction: Boolean
        synchronized(lock) {
            file = pendingFile ?: return
            requireUserAction = pendingRequireUserAction
        }
        if (!file.isFile) {
            failAndReset("The downloaded update is no longer available.", current.release)
            return
        }
        synchronized(lock) {
            if (!busy || _state.value !is UpdateState.NeedsInstallPermission) return
            _state.value = UpdateState.Installing(current.release)
        }
        workJob = scope.launch {
            commitInstall(current.release, file, requireUserAction)
        }
    }

    /**
     * Dismisses the prompt or a terminal status. Active download/installation
     * states cannot be dismissed.
     */
    fun dismiss() {
        when (val current = state.value) {
            is UpdateState.Available -> {
                synchronized(lock) {
                    promptDismissed = true
                    activeRelease = null
                }
                _state.value = UpdateState.Idle
            }
            is UpdateState.NeedsInstallPermission -> {
                val file = synchronized(lock) {
                    promptDismissed = true
                    busy = false
                    activeRelease = null
                    pendingFile.also { pendingFile = null }
                }
                cleanupDownloaded(file)
                _state.value = UpdateState.Idle
            }
            is UpdateState.Failed, is UpdateState.Installed -> {
                synchronized(lock) {
                    busy = false
                    activeRelease = null
                    activeSessionId = null
                    pendingFile = null
                }
                _state.value = UpdateState.Idle
            }
            else -> Unit
        }
    }

    /** Releases jobs and cached download files when the composition leaves. */
    fun release() {
        checkJob?.cancel()
        workJob?.cancel()
        resultsJob?.cancel()
        checkJob = null
        workJob = null
        resultsJob = null
        synchronized(lock) {
            if (_state.value !is UpdateState.AwaitingConfirmation) {
                cleanupUpdatesDir()
            }
            pendingFile = null
        }
    }

    private suspend fun fetchLatestRelease(): UpdateRelease? {
        val json = http.fetchText(GithubReleaseParser.API_LATEST_RELEASE_URL)
        return GithubReleaseParser.parseLatestStable(json, currentVersionName)
    }

    private fun onReleaseFound(release: UpdateRelease) {
        if (!enabled) return
        val startAutomatically = synchronized(lock) {
            if (promptDismissed) return
            activeRelease = release
            if (automaticUpdatesEnabled()) {
                true
            } else {
                _state.value = UpdateState.Available(release)
                false
            }
        }
        if (startAutomatically) {
            // Opt-in automatic updates: API 31+ may install without user action;
            // pre-31 and system override still fall back to the confirmation UI.
            startInstall(release, requireUserAction = false)
        }
    }

    private fun startInstall(release: UpdateRelease, requireUserAction: Boolean) {
        if (!enabled) return
        synchronized(lock) {
            if (busy) return
            busy = true
            activeRelease = release
            pendingRequireUserAction = requireUserAction
            _state.value = UpdateState.Downloading(release)
        }
        workJob = scope.launch {
            var downloaded: File? = null
            try {
                val file = withContext(ioDispatcher) {
                    val dir = updatesDir.apply { mkdirs() }
                    cleanupUpdatesDir()
                    val target = File(dir, "Hearthlane-${release.versionName}.apk")
                    val part = File(dir, "${target.name}.part")
                    downloaded = part
                    part.delete()
                    http.download(release.downloadUrl, part)
                    release.sha256?.let { expected ->
                        if (!UpdateCrypto.sha256Hex(part).equals(expected, ignoreCase = true)) {
                            throw UpdateException(
                                "The downloaded update failed integrity verification.",
                            )
                        }
                    }
                    if (!part.renameTo(target)) {
                        throw UpdateException("Could not prepare the downloaded update.")
                    }
                    downloaded = target
                    verifier.verify(target)
                    target
                }
                if (!installer.canRequestPackageInstalls()) {
                    synchronized(lock) { pendingFile = file }
                    _state.value = UpdateState.NeedsInstallPermission(release)
                    // busy and pendingRequireUserAction remain in place while
                    // waiting for permission; no duplicate install can start.
                    return@launch
                }
                commitInstall(release, file, requireUserAction)
            } catch (e: CancellationException) {
                cleanupDownloaded(downloaded)
                synchronized(lock) {
                    busy = false
                    activeRelease = null
                    pendingFile = null
                }
                throw e
            } catch (e: Exception) {
                cleanupDownloaded(downloaded)
                synchronized(lock) {
                    busy = false
                    activeRelease = null
                    pendingFile = null
                }
                _state.value = UpdateState.Failed(failureMessage(e), release)
            }
        }
    }

    private suspend fun commitInstall(
        release: UpdateRelease,
        file: File,
        requireUserAction: Boolean,
    ) {
        var createdSessionId: Int? = null
        try {
            _state.value = UpdateState.Installing(release)
            val sessionId = withContext(ioDispatcher) {
                installer.install(file, requireUserAction) { id ->
                    createdSessionId = id
                    activeSessionId = id
                }
            }
            createdSessionId = sessionId
            activeSessionId = sessionId
            cleanupDownloaded(file)
            synchronized(lock) { pendingFile = null }
            // The status broadcast can race ahead of commit() returning; never
            // overwrite a terminal Success/Failure state set by the receiver.
            if (_state.value is UpdateState.Installing) {
                _state.value = UpdateState.AwaitingConfirmation(release)
            }
        } catch (e: CancellationException) {
            cleanupDownloaded(file)
            throw e
        } catch (e: Exception) {
            cleanupDownloaded(file)
            createdSessionId?.let { installer.abandon(it) }
            synchronized(lock) {
                busy = false
                activeRelease = null
                activeSessionId = null
                pendingFile = null
            }
            _state.value = UpdateState.Failed("Could not start the system installer.", release)
        }
    }

    private fun onInstallResult(result: InstallResult) {
        val sessionId = activeSessionId ?: return
        if (result.sessionId != sessionId) return
        val release = activeRelease
        if (release == null) {
            synchronized(lock) { activeSessionId = null; busy = false }
            return
        }
        when (result) {
            is InstallResult.PendingUserAction -> {
                _state.value = UpdateState.AwaitingConfirmation(release)
            }
            is InstallResult.Success -> {
                synchronized(lock) {
                    activeSessionId = null
                    busy = false
                    activeRelease = null
                    pendingFile = null
                }
                cleanupUpdatesDir()
                _state.value = UpdateState.Installed(release)
            }
            is InstallResult.Failure -> {
                installer.abandon(result.sessionId)
                synchronized(lock) {
                    activeSessionId = null
                    busy = false
                    activeRelease = null
                    pendingFile = null
                }
                cleanupUpdatesDir()
                _state.value = UpdateState.Failed(result.message, release)
            }
        }
    }

    private fun failAndReset(message: String, release: UpdateRelease) {
        val file = synchronized(lock) {
            busy = false
            activeRelease = null
            pendingFile.also { pendingFile = null }
        }
        cleanupDownloaded(file)
        _state.value = UpdateState.Failed(message, release)
    }

    private fun failureMessage(error: Exception): String = when (error) {
        is UpdateException -> error.message ?: DEFAULT_FAILURE
        else -> DEFAULT_FAILURE
    }

    private fun cleanupDownloaded(file: File?) {
        if (file != null) {
            runCatching { file.delete() }
            val part = File(file.parentFile, "${file.name}.part")
            runCatching { part.delete() }
        }
    }

    private fun cleanupUpdatesDir() {
        runCatching {
            updatesDir.listFiles()?.forEach { if (it.isFile) it.delete() }
        }
    }

    companion object {
        private const val DEFAULT_FAILURE = "Could not download the update. Try again."

        fun prod(
            context: Context,
            scope: CoroutineScope,
            enabled: Boolean,
            automaticUpdatesEnabled: () -> Boolean,
        ): UpdateController = UpdateController(
            scope = scope,
            enabled = enabled,
            currentVersionName = BuildConfig.VERSION_NAME,
            updatesDir = File(context.cacheDir, "updates"),
            http = HttpUrlConnectionUpdateHttpClient(),
            verifier = ApkVerifier.forProd(context),
            installer = AndroidUpdateInstaller(context),
            automaticUpdatesEnabled = automaticUpdatesEnabled,
        )
    }
}
