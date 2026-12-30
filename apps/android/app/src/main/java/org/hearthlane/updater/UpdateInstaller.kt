package org.hearthlane.updater

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

internal object UpdateInstallProtocol {
    const val ACTION_INSTALL_RESULT = "org.hearthlane.updater.INSTALL_RESULT"
    const val EXTRA_SESSION_ID = "org.hearthlane.updater.SESSION_ID"
}

internal sealed interface InstallResult {
    val sessionId: Int

    data class PendingUserAction(override val sessionId: Int) : InstallResult
    data class Success(override val sessionId: Int) : InstallResult
    data class Failure(override val sessionId: Int, val message: String) : InstallResult

    companion object {
        fun fromStatus(sessionId: Int, status: Int): InstallResult = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> PendingUserAction(sessionId)
            PackageInstaller.STATUS_SUCCESS -> Success(sessionId)
            PackageInstaller.STATUS_FAILURE_ABORTED -> Failure(sessionId, "Update cancelled.")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> Failure(
                sessionId,
                "Update blocked by the system.",
            )
            PackageInstaller.STATUS_FAILURE_CONFLICT -> Failure(
                sessionId,
                "Update could not be installed because of an app conflict.",
            )
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> Failure(
                sessionId,
                "Update is not compatible with this device.",
            )
            PackageInstaller.STATUS_FAILURE_INVALID -> Failure(
                sessionId,
                "Update package is invalid.",
            )
            PackageInstaller.STATUS_FAILURE_STORAGE -> Failure(
                sessionId,
                "Not enough storage to install the update.",
            )
            PackageInstaller.STATUS_FAILURE_TIMEOUT -> Failure(
                sessionId,
                "Update timed out.",
            )
            else -> Failure(sessionId, "Update failed.")
        }
    }
}

/** In-process delivery of PackageInstaller status broadcasts to the controller. */
internal object UpdateInstallEvents {
    private val _results = MutableSharedFlow<InstallResult>(extraBufferCapacity = 8)
    val results: SharedFlow<InstallResult> = _results.asSharedFlow()

    fun publish(result: InstallResult) {
        _results.tryEmit(result)
    }
}

internal interface UpdateInstaller {
    fun canRequestPackageInstalls(): Boolean
    fun openInstallPermissionSettings(): Boolean

    /**
     * Commits a PackageInstaller session. When [requireUserAction] is false
     * (opt-in automatic updates), API 31+ requests USER_ACTION_NOT_REQUIRED
     * with the manifest declaration; otherwise it explicitly requests
     * confirmation. Pre-31 and any system override still surface through
     * STATUS_PENDING_USER_ACTION and the receiver's confirmation fallback.
     */
    fun install(apkFile: File, requireUserAction: Boolean, onSessionCreated: (Int) -> Unit): Int
    fun abandon(sessionId: Int)
}

internal class AndroidUpdateInstaller(context: Context) : UpdateInstaller {
    private val appContext = context.applicationContext

    override fun canRequestPackageInstalls(): Boolean =
        appContext.packageManager.canRequestPackageInstalls()

    override fun openInstallPermissionSettings(): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    override fun install(
        apkFile: File,
        requireUserAction: Boolean,
        onSessionCreated: (Int) -> Unit,
    ): Int {
        val packageInstaller = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        ).apply {
            setSize(apkFile.length())
            applyUserAction(requireUserAction)
        }
        val sessionId = packageInstaller.createSession(params)
        try {
            val session = packageInstaller.openSession(sessionId)
            try {
                session.openWrite("base.apk", 0, apkFile.length()).use { output ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(output)
                    }
                    output.flush()
                    session.fsync(output)
                }
                val resultIntent = Intent(appContext, UpdateInstallReceiver::class.java)
                    .setAction(UpdateInstallProtocol.ACTION_INSTALL_RESULT)
                    .putExtra(UpdateInstallProtocol.EXTRA_SESSION_ID, sessionId)
                val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE
                } else {
                    0
                }
                // The system installer fills in the confirmation intent/status
                // extras, so this PendingIntent must stay mutable on Android 12+.
                val pendingIntent = PendingIntent.getBroadcast(
                    appContext,
                    sessionId,
                    resultIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag,
                )
                onSessionCreated(sessionId)
                session.commit(pendingIntent.intentSender)
            } finally {
                runCatching { session.close() }
            }
            return sessionId
        } catch (e: Exception) {
            abandon(sessionId)
            throw e
        }
    }

    override fun abandon(sessionId: Int) {
        runCatching { appContext.packageManager.packageInstaller.abandonSession(sessionId) }
    }

    private fun PackageInstaller.SessionParams.applyUserAction(requireUserAction: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            applyUserActionS(requireUserAction)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun PackageInstaller.SessionParams.applyUserActionS(requireUserAction: Boolean) {
        setRequireUserAction(
            if (requireUserAction) {
                PackageInstaller.SessionParams.USER_ACTION_REQUIRED
            } else {
                PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
            },
        )
    }
}

/**
 * Receives PackageInstaller's status broadcasts. On STATUS_PENDING_USER_ACTION
 * it launches the system confirmation Intent supplied in EXTRA_INTENT; the
 * remaining statuses are forwarded to the in-process UpdateController.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getIntExtra(UpdateInstallProtocol.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE,
        )
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = confirmationIntent(intent)
            val launched = confirmation != null && runCatching {
                context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            if (launched) {
                UpdateInstallEvents.publish(InstallResult.PendingUserAction(sessionId))
            } else {
                UpdateInstallEvents.publish(
                    InstallResult.Failure(sessionId, "Could not open the system installer."),
                )
            }
            return
        }
        UpdateInstallEvents.publish(InstallResult.fromStatus(sessionId, status))
    }

    private fun confirmationIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_INSTALLER_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_INSTALLER_INTENT)
        }

    private companion object {
        // PackageInstaller's status-broadcast EXTRA_INTENT key (the system
        // confirmation activity Intent supplied with STATUS_PENDING_USER_ACTION).
        const val EXTRA_INSTALLER_INTENT = "android.content.pm.extra.INTENT"
    }
}
