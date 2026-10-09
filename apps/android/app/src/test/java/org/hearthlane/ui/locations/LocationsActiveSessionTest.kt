package org.hearthlane.ui.locations

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.hearthlane.location.MapActiveQueryController
import org.hearthlane.location.MapQueryReason
import org.hearthlane.location.MapQueryResult
import org.hearthlane.location.MapQueryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Locations active/inactive contract: ON_START drives active, ON_STOP (or
 * disposal) drives inactive, and the edges are idempotent so no duplicate query
 * loop can start. Returning to active must run an immediate query.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocationsActiveSessionTest {

    @Test
    fun `setActive is idempotent and only edges invoke callbacks`() {
        var activeCalls = 0
        var inactiveCalls = 0
        val session = LocationsActiveSession({ activeCalls++ }, { inactiveCalls++ })

        assertFalse(session.isActive)
        assertEquals(0, activeCalls)
        assertEquals(0, inactiveCalls)

        session.setActive(true)
        session.setActive(true)
        assertTrue(session.isActive)
        assertEquals(1, activeCalls)
        assertEquals(0, inactiveCalls)

        session.setActive(false)
        session.setActive(false)
        assertFalse(session.isActive)
        assertEquals(1, activeCalls)
        assertEquals(1, inactiveCalls)
    }

    @Test
    fun `background stops the query loop and foreground restarts it`() = runTest {
        var queries = 0
        val controller = MapActiveQueryController(
            query = {
                queries++
                MapQueryResult(MapQueryStatus.OK)
            },
            scope = backgroundScope,
        )
        val session = LocationsActiveSession(
            onActive = {
                controller.start()
                // The SSE session requests the initial sync once connected.
                controller.refresh(MapQueryReason.INITIAL)
            },
            onInactive = { controller.stop() },
        )

        session.setActive(true)
        runCurrent()
        assertEquals(1, queries)
        assertTrue(controller.state.value.running)

        session.setActive(false)
        runCurrent()
        assertFalse(controller.state.value.running)

        session.setActive(true)
        runCurrent()
        assertEquals("returning to Locations resynchronizes", 2, queries)
        assertTrue(controller.state.value.running)
        controller.stop()
    }

    @Test
    fun `repeated activation does not start a duplicate query loop`() = runTest {
        var starts = 0
        val session = LocationsActiveSession(
            onActive = { starts++ },
            onInactive = {},
        )
        session.setActive(true)
        session.setActive(true)
        session.setActive(true)
        assertEquals(1, starts)
    }
}
