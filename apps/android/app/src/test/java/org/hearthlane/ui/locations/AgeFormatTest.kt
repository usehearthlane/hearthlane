package org.hearthlane.ui.locations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic boundary tests for the age unit selection. Fixed display units:
 * minute = 60 min, day = 24 h, month = 30 days, year = 365 days. Counts floor.
 * No sleeps: every case passes an explicit duration.
 */
class AgeFormatTest {

    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val month = 30 * day
    private val year = 365 * day

    private fun assertBucket(unit: AgeUnit, count: Long, ageMs: Long) {
        assertEquals(AgeBucket(unit, count), ageBucket(ageMs))
    }

    @Test
    fun `just now below one minute`() = assertBucket(AgeUnit.JUST_NOW, 0L, 59_999L)

    @Test
    fun `negative age is just now`() = assertBucket(AgeUnit.JUST_NOW, 0L, -1L)

    @Test
    fun `exactly one minute is minutes`() = assertBucket(AgeUnit.MINUTES, 1L, minute)

    @Test
    fun `59 minutes`() = assertBucket(AgeUnit.MINUTES, 59L, 59 * minute + 59_000L)

    @Test
    fun `60 minutes becomes one hour`() = assertBucket(AgeUnit.HOURS, 1L, 60 * minute)

    @Test
    fun `61 minutes stays one hour`() = assertBucket(AgeUnit.HOURS, 1L, 61 * minute)

    @Test
    fun `23 hours 59 minutes`() = assertBucket(AgeUnit.HOURS, 23L, 23 * hour + 59 * minute)

    @Test
    fun `24 hours becomes one day`() = assertBucket(AgeUnit.DAYS, 1L, 24 * hour)

    @Test
    fun `24 hours one minute stays one day`() = assertBucket(AgeUnit.DAYS, 1L, 24 * hour + minute)

    @Test
    fun `29 days 23 hours`() = assertBucket(AgeUnit.DAYS, 29L, 29 * day + 23 * hour)

    @Test
    fun `30 days becomes one month`() = assertBucket(AgeUnit.MONTHS, 1L, 30 * day)

    @Test
    fun `30 days plus one minute stays one month`() = assertBucket(AgeUnit.MONTHS, 1L, 30 * day + minute)

    @Test
    fun `11 months equivalent`() = assertBucket(AgeUnit.MONTHS, 11L, 11 * month)

    @Test
    fun `12 months equivalent`() = assertBucket(AgeUnit.MONTHS, 12L, 12 * month)

    @Test
    fun `364 days is still months`() = assertBucket(AgeUnit.MONTHS, 12L, 364 * day)

    @Test
    fun `365 days becomes one year`() = assertBucket(AgeUnit.YEARS, 1L, 365 * day)

    @Test
    fun `366 days stays one year`() = assertBucket(AgeUnit.YEARS, 1L, 366 * day)

    @Test
    fun `730 days is two years`() = assertBucket(AgeUnit.YEARS, 2L, 730 * day)

    @Test
    fun `singular only for a count of one`() {
        assertTrue(AgeBucket(AgeUnit.DAYS, 1L).isSingular)
        assertFalse(AgeBucket(AgeUnit.DAYS, 2L).isSingular)
        assertTrue(AgeBucket(AgeUnit.MONTHS, 1L).isSingular)
        assertFalse(AgeBucket(AgeUnit.MONTHS, 2L).isSingular)
        assertTrue(AgeBucket(AgeUnit.YEARS, 1L).isSingular)
        assertFalse(AgeBucket(AgeUnit.YEARS, 2L).isSingular)
    }
}
