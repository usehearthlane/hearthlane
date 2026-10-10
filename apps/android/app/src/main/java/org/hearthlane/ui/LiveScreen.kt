package org.hearthlane.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.ImageLoader
import org.hearthlane.R
import org.hearthlane.controller.PlaybackSnapshotStore
import org.hearthlane.controller.RecentEventsController
import org.hearthlane.core.frigate.LiveQualityMode
import org.hearthlane.core.frigate.TransportKind
import org.hearthlane.core.connectivity.TsnetGateway
import org.hearthlane.thumbnail.CameraThumbnailModelFactory

/**
 * The camera screen: the live player pinned on top and, in portrait, the
 * camera's recent-events list directly below it (the list is content of this
 * screen, not an intermediate destination). The toolbar only carries the
 * screen's navigation (back); no playback or event actions are added.
 *
 * The player is pinned OUTSIDE any scrollable list, so scrolling the recent
 * events can never dispose it, release it, or reconnect the stream. Fullscreen
 * is a PRESENTATION-only transition, never a playback lifecycle transition:
 * the [LiveView] (and therefore the player and its go2rtc session) is composed
 * from one stable slot in every mode, so entering or exiting fullscreen only
 * changes the chrome (toolbar, system bars, orientation, insets). In landscape
 * and fullscreen the video dominates the screen (the list is a portrait
 * concern). The [RecentEventsController] is owned by the caller so it survives
 * recomposition and follows the camera context.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveScreen(
    cameraId: String,
    displayName: String,
    baseUrl: String,
    gateway: TsnetGateway,
    transport: TransportKind,
    connectAttempt: Int,
    networkTick: Int,
    qualityMode: LiveQualityMode,
    eventsController: RecentEventsController,
    thumbnailFactory: CameraThumbnailModelFactory,
    snapshotImageLoader: ImageLoader,
    playbackSnapshotStore: PlaybackSnapshotStore? = null,
    onBack: () -> Unit,
    onEventSelected: (String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val isLandscape = LocalConfiguration.current.orientation ==
        Configuration.ORIENTATION_LANDSCAPE

    var fullscreen by remember { mutableStateOf(false) }
    val eventsState by eventsController.state.collectAsState()
    val dayGroupLabel = rememberDayGroupLabel()

    // Back handler: exit fullscreen first, then navigate back.
    BackHandler(enabled = fullscreen) {
        fullscreen = false
    }

    // System bars and orientation management.
    DisposableEffect(fullscreen) {
        val window = activity?.window
        val controller = window?.let {
            WindowInsetsControllerCompat(it, it.decorView)
        }
        if (fullscreen) {
            // Hide system bars for immersive fullscreen.
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            controller?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            // Request landscape for fullscreen (activity has configChanges declared).
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            // Let content draw behind system bars.
            WindowCompat.setDecorFitsSystemWindows(window!!, false)
        } else {
            // Restore system bars.
            controller?.show(WindowInsetsCompat.Type.systemBars())
            // Restore unspecified orientation (follows sensor).
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            WindowCompat.setDecorFitsSystemWindows(window!!, true)
        }
        onDispose {
            // Restore on disposal (e.g., back navigation).
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            WindowCompat.setDecorFitsSystemWindows(window, true)
        }
    }

    // Fullscreen is a PRESENTATION-only transition. The [LiveView] below is
    // composed from one stable slot in every mode, so entering or exiting
    // fullscreen never disposes it: the player, its HLS session and the
    // discovery flow all survive the switch. Only the chrome changes (toolbar
    // hidden, system bars hidden, orientation to landscape, insets zeroed).
    val contentInsets = if (fullscreen) {
        WindowInsets(0, 0, 0, 0)
    } else {
        ScaffoldDefaults.contentWindowInsets
    }

    Scaffold(
        topBar = {
            if (!fullscreen) {
                TopAppBar(
                    title = { Text(displayName) },
                    colors = if (isLandscape) {
                        TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        )
                    } else {
                        TopAppBarDefaults.topAppBarColors()
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back_button),
                            )
                        }
                    },
                )
            }
        },
        contentWindowInsets = contentInsets,
    ) { innerPadding ->
        // The player is PINNED in a stable slot above the recent-events list
        // (never an item of the scrollable list). Scrolling the events must not
        // dispose the LiveView: a LazyColumn item that scrolls out of the
        // viewport is removed from composition, which would release the player,
        // recreate it and reconnect the go2rtc session on scroll-back. Only the
        // events list (a separate LazyColumn) scrolls; the player and its
        // stream session survive every scroll gesture.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            LiveView(
                cameraId = cameraId,
                baseUrl = baseUrl,
                gateway = gateway,
                transport = transport,
                connectAttempt = connectAttempt,
                networkTick = networkTick,
                qualityMode = qualityMode,
                modifier = if (fullscreen) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.fillMaxWidth()
                },
                playbackSnapshotStore = playbackSnapshotStore,
                fullscreen = fullscreen,
                onToggleFullscreen = { fullscreen = !fullscreen },
            )
            if (!fullscreen) {
                // The recent-events section scrolls only below the pinned
                // player; its list state survives recomposition and fullscreen
                // toggling.
                LazyColumn(
                    state = rememberLazyListState(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    recentEventsItems(
                        state = eventsState,
                        thumbnailFactory = thumbnailFactory,
                        snapshotImageLoader = snapshotImageLoader,
                        baseUrl = baseUrl,
                        controller = eventsController,
                        onEventSelected = onEventSelected,
                        dayGroupLabel = dayGroupLabel,
                    )
                }
            }
        }
    }
}
