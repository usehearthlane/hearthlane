package org.hearthlane.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.hearthlane.R
import org.hearthlane.updater.UpdateController
import org.hearthlane.updater.UpdateState

/**
 * Global, session-scoped update UI. The update check itself is nonblocking;
 * this dialog appears only when an update is available (once per session unless
 * automatic updates are opted in), while downloading/installing, or to report
 * a permission/terminal state.
 */
@Composable
internal fun UpdateDialog(
    controller: UpdateController,
    state: UpdateState,
) {
    when (state) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(stringResource(R.string.update_available_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.update_available_body,
                        state.release.versionName,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = controller::downloadAndInstall) {
                    Text(stringResource(R.string.update_download_and_install))
                }
            },
            dismissButton = {
                TextButton(onClick = controller::dismiss) {
                    Text(stringResource(R.string.update_not_now))
                }
            },
        )

        is UpdateState.NeedsInstallPermission -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(stringResource(R.string.update_permission_title)) },
            text = { Text(stringResource(R.string.update_permission_body)) },
            confirmButton = {
                TextButton(onClick = controller::openInstallPermissionSettings) {
                    Text(stringResource(R.string.update_permission_open_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = controller::dismiss) {
                    Text(stringResource(R.string.update_not_now))
                }
            },
        )

        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.update_downloading_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.update_downloading_body,
                        state.release.versionName,
                    ),
                )
            },
            confirmButton = {},
        )

        is UpdateState.Installing -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.update_installing_title)) },
            text = { Text(stringResource(R.string.update_installing_body)) },
            confirmButton = {},
        )

        is UpdateState.Installed -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(stringResource(R.string.update_installed_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.update_installed_body,
                        state.release.versionName,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = controller::dismiss) {
                    Text(stringResource(R.string.update_ok))
                }
            },
        )

        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(stringResource(R.string.update_failed_title)) },
            text = { Text(state.message) },
            confirmButton = {
                TextButton(onClick = controller::dismiss) {
                    Text(stringResource(R.string.update_ok))
                }
            },
        )

        // The system installer owns the screen while awaiting confirmation.
        is UpdateState.AwaitingConfirmation,
        UpdateState.Idle,
        UpdateState.UpToDate,
        -> Unit
    }
}
