package org.hearthlane.ui.locations

import android.content.Context
import org.hearthlane.R

/**
 * Deterministic, human-readable elapsed-time formatting for the Locations UI.
 *
 * This is display only: it never influences position/presence freshness, which
 * stays governed by the 10/60-minute policy in [org.hearthlane.core.relay.LocationFreshnessRules].
 *
 * Units are progressive and fixed (elapsed-time display, not calendar math):
 * 1 minute = 60_000 ms, 1 hour = 60 min, 1 day = 24 h, 1 month = 30 days,
 * 1 year = 365 days. Counts use integer/floor semantics, so the UI never claims
 * a larger unit before that unit has fully elapsed.
 *
 * Boundary decision: the month -> year switch happens at a full 365-day year,
 * not at 12x30=360 days, so the display never yields "0 years". Elapsed times
 * from 360 to 364 days still display as "12 months"; 365 days becomes "1 year".
 */
enum class AgeUnit { JUST_NOW, MINUTES, HOURS, DAYS, MONTHS, YEARS }

/** The chosen unit and its floored count (count is 0 for [AgeUnit.JUST_NOW]). */
data class AgeBucket(val unit: AgeUnit, val count: Long) {
    val isSingular: Boolean get() = count == 1L
}

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS
private const val MONTH_MS = 30 * DAY_MS
private const val YEAR_MS = 365 * DAY_MS

/** Selects the display unit for an elapsed duration. Negative ages are "just now". */
fun ageBucket(ageMs: Long): AgeBucket = when {
    ageMs < MINUTE_MS -> AgeBucket(AgeUnit.JUST_NOW, 0L)
    ageMs < HOUR_MS -> AgeBucket(AgeUnit.MINUTES, ageMs / MINUTE_MS)
    ageMs < DAY_MS -> AgeBucket(AgeUnit.HOURS, ageMs / HOUR_MS)
    ageMs < MONTH_MS -> AgeBucket(AgeUnit.DAYS, ageMs / DAY_MS)
    ageMs < YEAR_MS -> AgeBucket(AgeUnit.MONTHS, ageMs / MONTH_MS)
    else -> AgeBucket(AgeUnit.YEARS, ageMs / YEAR_MS)
}

/**
 * Localized age phrase (e.g. "3 h ago" / "há 3 h", "26 days ago" /
 * "há 26 dias") with correct singular/plural day/month/year. The result is
 * embedded in the position/presence label strings, so position and presence
 * always share exactly this formatting.
 */
fun formatAge(context: Context, ageMs: Long): String {
    val bucket = ageBucket(ageMs)
    val count = bucket.count
    return when (bucket.unit) {
        AgeUnit.JUST_NOW -> context.getString(R.string.locations_just_now)
        AgeUnit.MINUTES -> context.getString(R.string.locations_minutes_ago, count)
        AgeUnit.HOURS -> context.getString(R.string.locations_age_hours, count)
        AgeUnit.DAYS -> context.resources.getQuantityString(
            R.plurals.locations_age_days,
            count.toInt(),
            count,
        )
        AgeUnit.MONTHS -> context.resources.getQuantityString(
            R.plurals.locations_age_months,
            count.toInt(),
            count,
        )
        AgeUnit.YEARS -> context.resources.getQuantityString(
            R.plurals.locations_age_years,
            count.toInt(),
            count,
        )
    }
}
