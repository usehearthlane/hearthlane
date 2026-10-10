package org.hearthlane.ui.locations

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.hearthlane.R
import org.hearthlane.controller.RelayConnectionController
import org.hearthlane.controller.RelayProbeReason
import org.hearthlane.core.relay.DevicePresence
import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.RelayConnection
import org.hearthlane.location.DeviceLocationState
import org.hearthlane.location.LocationForegroundService
import org.hearthlane.location.LocationsQuery
import org.hearthlane.location.LocationsUiController
import org.hearthlane.location.MapActiveQueryController
import org.hearthlane.location.PositionState
import org.hearthlane.location.PublisherMode
import org.hearthlane.location.SseDiagnosticsMonitor
import org.hearthlane.location.SseLocationRefreshController
import org.hearthlane.location.MapQueryStatus
import org.hearthlane.location.hasCachedPosition
import org.hearthlane.location.resolvedAt
import org.hearthlane.location.toLastKnownMarker
import org.hearthlane.location.toMarker
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The family Locations screen: a live map of devices with a published
 * location, kept fresh while the screen is open.
 *
 * Behavior (the "map-active" contract):
 * - opening the screen probes the relay, opens the `GET /events` SSE session
 *   and performs one full GET synchronization once the subscription is
 *   confirmed; subsequent `location.updated` notifications trigger conflated
 *   refreshes (there is no periodic network polling);
 * - closing the screen cancels the SSE session, pending retries and the query
 *   loop (the last valid result stays in memory);
 * - while the screen is open the share service is bumped to the active cadence
 *   (and restored to the background cadence on close) when sharing is enabled;
 * - distinct states: never queried yet / no location shared / server
 *   unreachable / query error with the map intact.
 *
 * Layout: the device selector is rendered in an elevated layer ABOVE the map
 * (a top overlay), and the map is clipped to its bounds, so the selector is
 * never covered by map content, markers or controls during zoom/pan.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationsScreen(
    relayController: RelayConnectionController,
    sharingActive: Boolean,
    onBack: () -> Unit,
    syncLocalNickname: suspend () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    // The map is refreshed ONLY by the SSE session: one full GET after the
    // subscription is confirmed (`: connected`), one GET per `location.updated`
    // notification (conflated, never overlapping), and a full resync after every
    // reconnection. There is no periodic network polling. Results feed the SSE
    // diagnostics sync-error counter.
    val queryController = remember(relayController) {
        MapActiveQueryController(
            query = { LocationsQuery(client = { relayController.client() }).run() },
            scope = scope,
            onResult = { _, result ->
                SseDiagnosticsMonitor.update { s ->
                    s.copy(
                        syncErrorCount = s.syncErrorCount +
                            if (result.status == MapQueryStatus.OK) 0 else 1,
                    )
                }
            },
        )
    }

    // The SSE session drives the query controller. It reconnects automatically
    // with backoff and, after every `: connected`, triggers the full GET
    // synchronization. Successful relay probes (screen entry, manual Refresh,
    // network recovery) restart the stream so the new transport is used.
    val sseController = remember(relayController, queryController) {
        SseLocationRefreshController(
            scope = scope,
            clientProvider = { relayController.sseClient() },
            transportProvider = {
                (relayController.connection.value as? RelayConnection.Connected)?.transport?.name
            },
            onSync = { reason -> queryController.refresh(reason) },
            transportSignals = relayController.probeOutcomes,
        )
    }

    // Selection state shared by the selector and the map markers.
    val selectionController = remember { LocationsUiController(scope) }

    val result by queryController.state.collectAsState()
    val selectedDeviceId by selectionController.selectedDeviceId.collectAsState()
    val detailsVisible by selectionController.detailsVisible.collectAsState()
    val followDeviceId by selectionController.followDeviceId.collectAsState()
    val focusRequest by selectionController.focusRequests.collectAsState()
    val connection by relayController.connection.collectAsState()
    val connecting by relayController.connecting.collectAsState()

    // Live aging: re-classify freshness locally while the screen is open, so a
    // position naturally crosses AVAILABLE -> STALE -> UNKNOWN (and presence
    // RECENT -> OLD) without any relay request, location acquisition or publish.
    val nowMs by rememberNowMs(AGING_TICK_MS)

    // Back while the details panel is open closes only the panel (the selection
    // stays); Back with the panel closed navigates normally.
    BackHandler(enabled = detailsVisible) {
        selectionController.hideDetails()
    }

    // The Locations "active" contract follows the STARTED Android lifecycle, not
    // just composition disposal: pressing Home stops the activity but keeps the
    // composition alive, so an onDispose-only effect would leave the query loop
    // running and the foreground service stuck in MAP_ACTIVE. ON_START -> active
    // (query loop + MAP_ACTIVE); ON_STOP / disposal -> inactive (query loop
    // stopped + BACKGROUND). Location sharing is never stopped here: only the
    // cadence mode changes, so background acquisition/publishing continues.
    val lifecycleOwner = LocalLifecycleOwner.current
    val sharing = rememberUpdatedState(sharingActive)
    val activeSession = remember(queryController, sseController) {
        LocationsActiveSession(
            onActive = {
                queryController.start()
                sseController.start()
                if (sharing.value) {
                    ContextCompat.startForegroundService(
                        context,
                        LocationForegroundService.intent(context, PublisherMode.MAP_ACTIVE),
                    )
                }
            },
            onInactive = {
                sseController.stop()
                queryController.stop()
                if (sharing.value) {
                    ContextCompat.startForegroundService(
                        context,
                        LocationForegroundService.intent(context, PublisherMode.BACKGROUND),
                    )
                }
            },
        )
    }
    DisposableEffect(lifecycleOwner, activeSession) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> activeSession.setActive(true)
                Lifecycle.Event.ON_STOP -> activeSession.setActive(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // Sync with the state at composition time; the observer only sees changes.
        activeSession.setActive(
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
        )
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            activeSession.setActive(false)
        }
    }

    // Probe on entry; manual Refresh probes again and refreshes on success.
    LaunchedEffect(Unit) { relayController.probe(RelayProbeReason.SCREEN_ENTRY) }

    val connected = connection is RelayConnection.Connected
    // Re-sync the local nickname once the relay becomes reachable (best-effort
    // "sync later" after a first-run Setup that had no relay yet).
    LaunchedEffect(connected) {
        if (connected) syncLocalNickname()
    }

    // Manual Refresh: probe the relay; the refresh bridge fires the immediate
    // query when the probe succeeds. A failed probe keeps the cached map.
    val onManualRefresh: () -> Unit = {
        relayController.probe(RelayProbeReason.MANUAL_REFRESH)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.locations_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back_button),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val devices = result.devices
        // Re-classify against the ticking clock. The raw timestamps live in the
        // query result, so this is pure and never touches the relay.
        val agedDevices = remember(devices, nowMs) { devices.map { it.resolvedAt(nowMs) } }
        val mapMarkers = agedDevices.mapNotNull { it.toMarker() }
        // Historical (last-known) projections exist for every UNKNOWN position
        // with valid coordinates and are rendered simultaneously and separately
        // from mapMarkers, so normal markers, accuracy circles, stale styling
        // and the initial auto-fit stay untouched.
        val lastKnownMarkers = agedDevices.mapNotNull { it.toLastKnownMarker() }
        // Cached last-known data still counts as data for the connectivity
        // banner: UNKNOWN is not "nothing was loaded".
        val hasCachedData = hasCachedPosition(agedDevices)
        val showHistoricalHint = mapMarkers.isEmpty() && lastKnownMarkers.isNotEmpty()
        val emptyMessage = locationsMapMessage(
            deviceCount = agedDevices.size,
            normalMarkerCount = mapMarkers.size,
            lastKnownCount = lastKnownMarkers.size,
        )
        val relayUnreachable =
            connection is RelayConnection.Failed ||
                (result.status == MapQueryStatus.RELAY_UNREACHABLE && !connecting)
        val queryFailed = result.status == MapQueryStatus.ERROR
        // A relay probe (screen entry, manual Refresh or network recovery) is a
        // visible refresh. With cached data the progress stays in the compact
        // banner; without data the center message owns it.
        val refreshing = connecting
        val showCenterProgress = agedDevices.isEmpty() && refreshing

        // Drop the selection when the selected device disappears from the result.
        LaunchedEffect(agedDevices) {
            selectionController.onMarkersChanged(agedDevices.map { it.deviceId }.toSet())
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val selectedDevice = selectedDeviceId?.let { id ->
                agedDevices.firstOrNull { it.deviceId == id }
            }
            // Position age (from recordedAt) and device presence are separate lines;
            // presence never alters the position text.
            val positionText = selectedDevice?.let { devicePositionText(it, nowMs) }
            val presence = selectedDevice?.presence
            StatusBanner(
                refreshing = refreshing && agedDevices.isNotEmpty(),
                showError = !refreshing && (queryFailed || relayUnreachable) && agedDevices.isNotEmpty(),
                hasData = hasCachedData,
                onRetry = onManualRefresh,
            )

            // The map fills the remaining space; the selector floats above it in
            // an elevated, backgrounded layer so it can never be overlapped.
            Box(modifier = Modifier.fillMaxSize()) {
                LocationsMap(
                    devices = mapMarkers,
                    lastKnownMarkers = lastKnownMarkers,
                    selectedDeviceId = selectedDeviceId,
                    followDeviceId = followDeviceId,
                    focusRequest = focusRequest,
                    onDeviceSelected = { deviceId ->
                        selectionController.selectDevice(deviceId, hasCoordinates = true)
                    },
                    onMapEmptyTap = { selectionController.clearSelection() },
                    onUserCameraDrag = { selectionController.clearSelection() },
                    modifier = Modifier.fillMaxSize(),
                )

                when {
                    showCenterProgress ->
                        CenterMessage(
                            showProgress = true,
                            message = stringResource(R.string.locations_connecting),
                        )
                    agedDevices.isEmpty() && relayUnreachable ->
                        CenterMessage(
                            message = stringResource(R.string.locations_connection_error),
                            onRetry = onManualRefresh,
                        )
                    agedDevices.isEmpty() && queryFailed ->
                        CenterMessage(
                            message = stringResource(R.string.locations_error),
                            onRetry = onManualRefresh,
                        )
                    result.status == MapQueryStatus.OK -> when (emptyMessage) {
                        // No devices at all, or devices that never supplied a
                        // usable position: nothing has been shared yet.
                        LocationsMapMessage.NO_DEVICES,
                        LocationsMapMessage.NO_POSITION,
                        -> CenterMessage(
                            message = stringResource(R.string.locations_empty),
                            subtitle = stringResource(R.string.locations_never_shared),
                        )
                        // Only UNKNOWN last-known markers are plotted: no
                        // full-screen message (the map is not empty); the
                        // compact historical hint below communicates it.
                        LocationsMapMessage.LAST_KNOWN_ONLY -> Unit
                        LocationsMapMessage.NONE -> Unit
                    }
                }

                // Compact, localized indication when every plotted position is a
                // historical (UNKNOWN) last-known marker, instead of a full-screen
                // empty-map message.
                if (showHistoricalHint && result.status == MapQueryStatus.OK) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 64.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shadowElevation = 3.dp,
                    ) {
                        Text(
                            text = stringResource(R.string.locations_showing_last_known),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                if (agedDevices.isNotEmpty()) {
                    DeviceChips(
                        devices = agedDevices,
                        selectedDeviceId = selectedDeviceId,
                        onSelect = { deviceId ->
                            selectionController.selectDevice(
                                deviceId,
                                hasCoordinates = mapMarkers.any { it.deviceId == deviceId } ||
                                    lastKnownMarkers.any { it.deviceId == deviceId },
                            )
                        },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp)
                            .zIndex(1f),
                    )
                }

                // Compact detail sheet for the selected device, floating at the
                // bottom so the map stays the dominant element (no scrim, no
                // navigation). Coordinates are only shown here; they never reach
                // Diagnostics/logs.
                if (detailsVisible && selectedDevice != null) {
                    val detail = remember(selectedDevice) { buildDeviceDetail(selectedDevice) }
                    val copiedMessage = stringResource(R.string.locations_copied)
                    val navigateLabel = stringResource(R.string.locations_navigate)
                    val navigateUnavailable = stringResource(R.string.locations_navigate_unavailable)
                    DeviceDetailSheet(
                        detail = detail,
                        positionText = positionText,
                        presence = presence,
                        onCopy = {
                            if (detail.coordinates != null) {
                                clipboard.setText(AnnotatedString(detail.coordinates))
                                scope.launch {
                                    snackbarHostState.showSnackbar(copiedMessage)
                                }
                            }
                        },
                        onNavigate = {
                            val lat = detail.latitude
                            val lon = detail.longitude
                            if (lat != null && lon != null) {
                                val uri = Uri.parse(navigationUriString(lat, lon))
                                val intent = Intent(Intent.ACTION_VIEW, uri)
                                // The native Android chooser lets the user pick the
                                // navigation app; nothing is launched automatically.
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(intent, navigateLabel),
                                    )
                                }.onFailure {
                                    // No compatible app / ActivityNotFoundException.
                                    scope.launch { snackbarHostState.showSnackbar(navigateUnavailable) }
                                }
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .zIndex(1f),
                    )
                }
            }
        }
    }
}

/**
 * Single status strip above the map, shown only for transient states
 * (refreshing, query failure, unreachable). Relay connectivity is an
 * independent dimension from position/presence freshness: the local aging of
 * the last snapshot keeps running while the banner reports the sync problem.
 *
 * While [refreshing] the strip shows progress and hides the Retry action, so a
 * refresh can never look like a dead button and duplicate taps are suppressed.
 */
@Composable
private fun StatusBanner(
    refreshing: Boolean,
    showError: Boolean,
    hasData: Boolean,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            refreshing -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Text(
                    text = stringResource(R.string.locations_refreshing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            showError -> {
                Text(
                    // When a last snapshot is still shown, say explicitly that
                    // it is not syncing instead of a bare "could not load".
                    text = if (hasData) {
                        stringResource(R.string.locations_data_not_syncing)
                    } else {
                        stringResource(R.string.locations_error)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRetry) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.retry_button),
                    )
                }
            }
        }
    }
}

/**
 * Re-classifies a device's position age against [nowMs], from `recordedAt`
 * only. UNKNOWN keeps the last-known coordinates but is never labeled as
 * current; a future timestamp shows no age at all (conservative policy).
 */
@Composable
private fun devicePositionText(device: DeviceLocationState, nowMs: Long): String? {
    // NO_POSITION has no position line; the coordinates row already says
    // "No location available" without inventing anything.
    val known = device.position as? PositionState.Known ?: return null
    val age = nowMs - known.recordedAtEpochMs
    return when (known.freshness) {
        PositionFreshness.AVAILABLE ->
            stringResource(R.string.locations_updated_at, ageAgo(age))
        PositionFreshness.STALE ->
            stringResource(R.string.locations_last_position, ageAgo(age))
        PositionFreshness.UNKNOWN ->
            if (age >= 0) {
                stringResource(R.string.locations_last_known_location, ageAgo(age))
            } else {
                stringResource(R.string.locations_last_known_location_no_age)
            }
    }
}

/**
 * Device presence indicator. Independent from the position line: an online
 * device is not implied to have a fresh GPS position. UNKNOWN (no authoritative
 * evidence) renders nothing rather than a guessed Online/Offline.
 */
@Composable
private fun PresenceStatus(presence: DevicePresence?, modifier: Modifier = Modifier) {
    when (presence) {
        DevicePresence.ONLINE -> PresenceBadge(
            online = true,
            label = stringResource(R.string.locations_online),
            modifier = modifier,
        )
        DevicePresence.OFFLINE -> PresenceBadge(
            online = false,
            label = stringResource(R.string.locations_offline),
            modifier = modifier,
        )
        DevicePresence.UNKNOWN, null -> Unit
    }
}

/**
 * One status badge: a filled dot for online and a hollow ring for offline, plus
 * an explicit label, so status is never conveyed by color alone.
 */
@Composable
private fun PresenceBadge(online: Boolean, label: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (online) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ageAgo(ageMs: Long): String = formatAge(LocalContext.current, ageMs)

/**
 * A lightweight wall-clock ticker for the Locations screen only. It produces a
 * new `now` every [intervalMs] while composed (and stops automatically when the
 * screen leaves), so freshness ages locally without a relay request, location
 * acquisition or publish.
 */
@Composable
private fun rememberNowMs(intervalMs: Long): State<Long> = produceState(
    initialValue = System.currentTimeMillis(),
) {
    while (true) {
        delay(intervalMs)
        value = System.currentTimeMillis()
    }
}

/**
 * Device selector: one chip per device, drawn in an elevated panel above the
 * map. Each chip shows the same device color as its map marker; the selected
 * chip is visually highlighted and shares the single [selectedDeviceId].
 */
@Composable
private fun DeviceChips(
    devices: List<DeviceLocationState>,
    selectedDeviceId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(devices, key = { it.deviceId }) { device ->
                DeviceChip(
                    device = device,
                    selected = device.deviceId == selectedDeviceId,
                    onClick = { onSelect(device.deviceId) },
                )
            }
        }
    }
}

@Composable
private fun DeviceChip(
    device: DeviceLocationState,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val dotColor = DeviceColorResolver.colorFor(device.deviceId)
    Surface(
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = device.label,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/**
 * Compact detail sheet for the selected device, floating at the bottom over the
 * map. Shows nickname, the location-age line, the presence indicator, precision,
 * the coordinate pair and the copy/navigate actions (when valid coordinates
 * exist). The map stays visible and dominant; there is no scrim or navigation.
 */
@Composable
private fun DeviceDetailSheet(
    detail: DeviceDetailUiState,
    positionText: String?,
    presence: DevicePresence?,
    onCopy: () -> Unit,
    onNavigate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = detail.label,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (positionText != null) {
                Text(
                    text = positionText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PresenceStatus(presence)
            Spacer(Modifier.height(4.dp))
            DetailRow(
                label = stringResource(R.string.locations_precision_label),
                value = detail.accuracyLabel
                    ?: stringResource(R.string.locations_accuracy_unavailable),
            )
            if (detail.coordinates != null) {
                DetailRow(
                    label = stringResource(R.string.locations_coordinates_label),
                    value = detail.coordinates,
                )
            } else {
                DetailRow(
                    label = stringResource(R.string.locations_coordinates_label),
                    value = stringResource(R.string.locations_no_location),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onCopy, enabled = detail.canCopy) {
                    Text(stringResource(R.string.locations_copy_location))
                }
                // Navigate opens the selected device's last recorded coordinates
                // through Android's native application chooser; present only for
                // valid coordinates (AVAILABLE, STALE or UNKNOWN last-known).
                if (detail.canNavigate) {
                    TextButton(onClick = onNavigate) {
                        Text(stringResource(R.string.locations_navigate))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun CenterMessage(
    message: String,
    subtitle: String? = null,
    showProgress: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (showProgress) {
            CircularProgressIndicator()
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (onRetry != null) {
            OutlinedButton(
                onClick = onRetry,
                modifier = Modifier.padding(top = 16.dp),
            ) {
                Text(stringResource(R.string.retry_button))
            }
        }
    }
}

/** Local freshness re-evaluation cadence while the Locations screen is open. */
private const val AGING_TICK_MS = 1_000L