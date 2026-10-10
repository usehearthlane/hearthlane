package org.hearthlane.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import org.hearthlane.controller.RecentEventsController
import org.hearthlane.core.connectivity.HttpBytesGetter
import org.hearthlane.core.connectivity.HttpBytesResult
import org.hearthlane.core.frigate.FrigateConnection
import org.hearthlane.core.frigate.FrigateEventApi
import org.hearthlane.core.frigate.LiveQualityMode
import org.hearthlane.core.frigate.TransportKind
import org.hearthlane.core.connectivity.TsnetGateway
import org.hearthlane.test.FakeTsnetGateway
import org.hearthlane.test.fakeSnapshotImageLoader
import org.hearthlane.thumbnail.CameraThumbnailModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Robolectric/Compose tests for the camera screen ([LiveScreen]): the live
 * player is rendered together with the camera's recent-events list directly
 * below it (no intermediate list screen), and no playback/history action exists
 * in the toolbar.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val imageLoader = fakeSnapshotImageLoader(context)
    private val factory = CameraThumbnailModelFactory(
        connection = MutableStateFlow(FrigateConnection.Connected(TransportKind.TAILSCALE, "0.17.1")),
        gateway = FakeTsnetGateway(),
    )

    private val streamsJson = """{"backyard":{},"hall":{}}"""
    private val masterPlaylist =
        """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
        playlist.m3u8?id=backyard
        """.trimIndent()

    @Test
    fun `camera screen renders the live player and the recent events list`() = runTest {
        val gateway = RoutingTsnetGateway()
        val events = createEventsController(eventsGetter())

        composeTestRule.setContent { screen(gateway, events) }
        composeTestRule.waitForIdle()
        events.loadInitial()
        advanceUntilIdle()
        composeTestRule.waitForIdle()

        // The live player was started for the selected camera.
        assertTrue(
            "the live player must target the selected camera stream",
            gateway.requestedUrls.any { it.contains("stream.m3u8") && it.contains("src=backyard") },
        )
        // The recent-events list is rendered on the camera screen.
        composeTestRule.onNodeWithText("Recent events").assertIsDisplayed()
        composeTestRule.onNodeWithText("Person").assertIsDisplayed()
    }

    @Test
    fun `tapping an event on the camera screen invokes onEventSelected`() = runTest {
        var selected: String? = null
        val events = createEventsController(eventsGetter())

        composeTestRule.setContent {
            screen(RoutingTsnetGateway(), events, onEventSelected = { selected = it })
        }
        composeTestRule.waitForIdle()
        events.loadInitial()
        advanceUntilIdle()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Person").performClick()

        assertTrue("the tapped event must report its id", selected == "a")
    }

    @Test
    fun `the toolbar has no playback or history action`() = runTest {
        val events = createEventsController(eventsGetter())

        composeTestRule.setContent { screen(RoutingTsnetGateway(), events) }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Play").assertDoesNotExist()
        composeTestRule.onNodeWithText("Play again").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Recent events").assertDoesNotExist()
    }

    @Test
    fun `toggling fullscreen neither recreates nor releases the live player`() = runTest {
        val gateway = RoutingTsnetGateway()
        val events = createEventsController(eventsGetter())

        composeTestRule.setContent { screen(gateway, events) }
        composeTestRule.waitForIdle()
        advanceUntilIdle()
        composeTestRule.waitForIdle()

        fun logLines(containing: String): Int = ShadowLog.getLogs().count {
            it.tag == "Hearthlane" && it.msg.contains(containing)
        }

        // The initial entry created exactly one player and released nothing.
        val createdBefore = logLines("player created for transport=")
        val releasedBefore = logLines("player released")
        assertTrue("the live view must have created a player", createdBefore >= 1)
        assertEquals("no player is released while the screen is open", 0, releasedBefore)

        // Enter fullscreen: a presentation-only change, the player must survive
        // (same instance, same stream session).
        composeTestRule.onNodeWithContentDescription("Enter fullscreen").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Exit fullscreen").assertIsDisplayed()

        // Exit fullscreen: again presentation-only.
        composeTestRule.onNodeWithContentDescription("Exit fullscreen").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Enter fullscreen").assertIsDisplayed()

        // Repeated toggles must never accumulate players or releases.
        repeat(3) {
            composeTestRule.onNodeWithContentDescription("Enter fullscreen").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithContentDescription("Exit fullscreen").assertIsDisplayed()
            composeTestRule.onNodeWithContentDescription("Exit fullscreen").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithContentDescription("Enter fullscreen").assertIsDisplayed()
        }

        assertEquals(
            "fullscreen toggles must never create another player",
            createdBefore,
            logLines("player created for transport="),
        )
        assertEquals(
            "fullscreen toggles must never release the player",
            releasedBefore,
            logLines("player released"),
        )
    }

    @Test
    fun `scrolling the event list never recreates or releases the live player`() = runTest {
        val gateway = RoutingTsnetGateway()
        val events = createEventsController(
            getter = manyEventsGetter(40),
            limit = 40,
        )

        composeTestRule.setContent { screen(gateway, events) }
        composeTestRule.waitForIdle()
        events.loadInitial()
        advanceUntilIdle()
        composeTestRule.waitForIdle()

        fun logLines(containing: String): Int = ShadowLog.getLogs().count {
            it.tag == "Hearthlane" && it.msg.contains(containing)
        }

        val createdBefore = logLines("player created for transport=")
        val releasedBefore = logLines("player released")
        val discoveriesBefore = gateway.requestedUrls.count { it.contains("/api/go2rtc/streams") }

        // Scroll the recent-events list far down and back up. With the player
        // pinned outside the scrollable list, the LiveView (and its stream
        // session) must survive every scroll gesture.
        repeat(8) {
            composeTestRule.onRoot().performTouchInput { swipeUp() }
            composeTestRule.waitForIdle()
        }
        repeat(8) {
            composeTestRule.onRoot().performTouchInput { swipeDown() }
            composeTestRule.waitForIdle()
        }

        assertEquals(
            "scrolling the events must never create another player",
            createdBefore,
            logLines("player created for transport="),
        )
        assertEquals(
            "scrolling the events must never release the player",
            releasedBefore,
            logLines("player released"),
        )
        assertEquals(
            "scrolling the events must never trigger a new stream discovery",
            discoveriesBefore,
            gateway.requestedUrls.count { it.contains("/api/go2rtc/streams") },
        )
    }

    @Composable
    private fun screen(
        gateway: RoutingTsnetGateway,
        events: RecentEventsController,
        onEventSelected: (String) -> Unit = {},
    ) {
        LiveScreen(
            cameraId = "backyard",
            displayName = "Backyard",
            baseUrl = "http://frigate:5000",
            gateway = gateway,
            transport = TransportKind.TAILSCALE,
            connectAttempt = 1,
            networkTick = 0,
            qualityMode = LiveQualityMode.AUTO,
            eventsController = events,
            thumbnailFactory = factory,
            snapshotImageLoader = imageLoader,
            onBack = {},
            onEventSelected = onEventSelected,
        )
    }

    private fun TestScope.createEventsController(
        getter: HttpBytesGetter,
        limit: Int = 2,
    ): RecentEventsController =
        RecentEventsController(
            api = FrigateEventApi(getter),
            cameraId = "backyard",
            baseUrl = { "http://frigate:5000" },
            limit = limit,
            scope = this,
        )

    private fun eventsGetter(): HttpBytesGetter =
        object : HttpBytesGetter {
            override suspend fun getBytes(url: String, timeoutMs: Long): HttpBytesResult =
                HttpBytesResult(
                    200,
                    "application/json",
                    url,
                    """[{"id":"a","camera":"backyard","label":"person","start_time":1787072293.5,"end_time":1787072303.5,"has_clip":true,"has_snapshot":true,"zones":[]}]""".toByteArray(),
                )
        }

    /** An events response with [count] distinct events so the list overflows. */
    private fun manyEventsGetter(count: Int): HttpBytesGetter =
        object : HttpBytesGetter {
            override suspend fun getBytes(url: String, timeoutMs: Long): HttpBytesResult {
                val events = buildList {
                    repeat(count) { i ->
                        val start = 1787072293.5 + i * 60.0
                        add(
                            """{"id":"e$i","camera":"backyard","label":"person","start_time":$start,"end_time":${start + 10.0},"has_clip":true,"has_snapshot":true,"zones":[]}""",
                        )
                    }
                }
                return HttpBytesResult(
                    200,
                    "application/json",
                    url,
                    "[${events.joinToString(",")}]".toByteArray(),
                )
            }
        }

    private inner class RoutingTsnetGateway : TsnetGateway {
        val requestedUrls = mutableListOf<String>()

        override suspend fun ensureRunning() = Unit
        override suspend fun stopIfRunning() = Unit
        override suspend fun reset() = Unit

        override suspend fun httpGet(url: String, timeoutMs: Long): String {
            requestedUrls.add(url)
            return if (url.contains("/api/go2rtc/streams")) streamsJson else masterPlaylist
        }

        override suspend fun httpGetBytes(url: String, timeoutMs: Long): HttpBytesResult {
            requestedUrls.add(url)
            val body = when {
                url.contains("/api/go2rtc/streams") -> streamsJson.toByteArray()
                else -> masterPlaylist.toByteArray()
            }
            return HttpBytesResult(200, "application/json", url, body)
        }
    }
}