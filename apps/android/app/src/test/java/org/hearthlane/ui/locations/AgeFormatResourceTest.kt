package org.hearthlane.ui.locations

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.hearthlane.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Localized rendering tests for [formatAge] and for how the localized phrase
 * composes into the Locations detail labels. English and pt-BR are both pinned
 * so singular/plural (day/month/year) cannot silently regress.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgeFormatResourceTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val month = 30 * day

    @Test
    fun `english age phrases`() {
        assertEquals("just now", formatAge(context, 59_999L))
        assertEquals("42 min ago", formatAge(context, 42 * minute))
        assertEquals("3 h ago", formatAge(context, 3 * hour))
        assertEquals("1 day ago", formatAge(context, 24 * hour))
        assertEquals("2 days ago", formatAge(context, 2 * day))
        assertEquals("26 days ago", formatAge(context, 26 * day))
        assertEquals("1 month ago", formatAge(context, 30 * day))
        assertEquals("2 months ago", formatAge(context, 2 * month))
        assertEquals("1 year ago", formatAge(context, 365 * day))
        assertEquals("2 years ago", formatAge(context, 730 * day))
    }

    @Test
    fun `english detail labels compose`() {
        assertEquals(
            "Last known location 26 days ago",
            context.getString(R.string.locations_last_known_location, formatAge(context, 26 * day)),
        )
        assertEquals(
            "Seen 3 h ago",
            context.getString(R.string.locations_device_seen, formatAge(context, 3 * hour)),
        )
        assertEquals(
            "Last position 1 day ago",
            context.getString(R.string.locations_last_position, formatAge(context, 24 * hour)),
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "pt-rBR")
    fun `pt br age phrases`() {
        assertEquals("agora mesmo", formatAge(context, 59_999L))
        assertEquals("há 42 min", formatAge(context, 42 * minute))
        assertEquals("há 3 h", formatAge(context, 3 * hour))
        assertEquals("há 1 dia", formatAge(context, 24 * hour))
        assertEquals("há 2 dias", formatAge(context, 2 * day))
        assertEquals("há 26 dias", formatAge(context, 26 * day))
        assertEquals("há 1 mês", formatAge(context, 30 * day))
        assertEquals("há 2 meses", formatAge(context, 2 * month))
        assertEquals("há 1 ano", formatAge(context, 365 * day))
        assertEquals("há 2 anos", formatAge(context, 730 * day))
    }

    @Test
    @Config(sdk = [34], qualifiers = "pt-rBR")
    fun `pt br detail labels compose`() {
        assertEquals(
            "Última localização conhecida há 26 dias",
            context.getString(R.string.locations_last_known_location, formatAge(context, 26 * day)),
        )
        assertEquals(
            "Visto há 3 h",
            context.getString(R.string.locations_device_seen, formatAge(context, 3 * hour)),
        )
        assertEquals(
            "Última posição há 1 dia",
            context.getString(R.string.locations_last_position, formatAge(context, 24 * hour)),
        )
    }
}
