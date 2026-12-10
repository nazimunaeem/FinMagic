package com.finmagic.data.local

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class BillingDayBucket(
    val dayStartMillis: Long,
    val dayEndMillis: Long,
    val dayOfMonth: Int,
    val shortLabel: String,
    val fullLabel: String
)

/**
 * Resolves custom monthly cycle boundaries based on the user's configured Start of Month Day (`1..31`).
 *
 * Boundary rule:
 * - `startDay < 15`: labeled month `(Y, M)` starts on day `startDay` of calendar month `(Y, M)`.
 *   Example (`startDay = 14`): 14 Nov .. 13 Dec = November.
 * - `startDay >= 15`: labeled month `(Y, M)` starts on day `startDay` of the previous calendar month `(Y, M) - 1`.
 *   Example (`startDay = 15`): 15 Nov .. 14 Dec = December (14 Nov counts in November, 15 Nov in December).
 *   Example (`startDay = 25`): 25 Nov .. 24 Dec = December.
 */
object BillingCycle {

    const val DEFAULT_START_DAY = 1
    const val MIN_START_DAY = 1
    const val MAX_START_DAY = 31
    const val NEXT_MONTH_RULE_THRESHOLD = 15

    fun sanitizeStartDay(startDay: Int): Int = startDay.coerceIn(MIN_START_DAY, MAX_START_DAY)

    /** Shifts a `(year, zeroBasedMonth)` pair by [delta] months. */
    fun stepMonth(year: Int, month: Int, delta: Int): Pair<Int, Int> {
        val total = year * 12 + month + delta
        val ny = Math.floorDiv(total, 12)
        val nm = Math.floorMod(total, 12)
        return ny to nm
    }

    /** Clamps [startDay] to the valid day range of calendar `(year, zeroBasedMonth)`. */
    fun clampDayInCalendarMonth(year: Int, month: Int, startDay: Int): Int {
        val safe = sanitizeStartDay(startDay)
        val cal = Calendar.getInstance().apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        return safe.coerceAtMost(cal.getActualMaximum(Calendar.DAY_OF_MONTH))
    }

    /** Inclusive start timestamp (`00:00:00.000` local time) for labeled billing `(year, zeroBasedMonth)`. */
    fun startOfMonth(year: Int, month: Int, startDay: Int = DEFAULT_START_DAY): Long {
        val safe = sanitizeStartDay(startDay)
        val (anchorYear, anchorMonth) = if (safe >= NEXT_MONTH_RULE_THRESHOLD) {
            stepMonth(year, month, -1)
        } else {
            year to month
        }
        val clampedDay = clampDayInCalendarMonth(anchorYear, anchorMonth, safe)
        return Calendar.getInstance().apply {
            clear()
            set(Calendar.YEAR, anchorYear)
            set(Calendar.MONTH, anchorMonth)
            set(Calendar.DAY_OF_MONTH, clampedDay)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /** Exclusive end timestamp (`startOfMonth` of the following month). */
    fun endOfMonthExclusive(year: Int, month: Int, startDay: Int = DEFAULT_START_DAY): Long {
        val (nextY, nextM) = stepMonth(year, month, +1)
        return startOfMonth(nextY, nextM, startDay)
    }

    /** Inclusive end timestamp (`endOfMonthExclusive - 1L`). */
    fun endOfMonthInclusive(year: Int, month: Int, startDay: Int = DEFAULT_START_DAY): Long =
        endOfMonthExclusive(year, month, startDay) - 1L

    fun startOfYear(year: Int, startDay: Int = DEFAULT_START_DAY): Long =
        startOfMonth(year, Calendar.JANUARY, startDay)

    fun endOfYearExclusive(year: Int, startDay: Int = DEFAULT_START_DAY): Long =
        endOfMonthExclusive(year, Calendar.DECEMBER, startDay)

    fun endOfYearInclusive(year: Int, startDay: Int = DEFAULT_START_DAY): Long =
        endOfYearExclusive(year, startDay) - 1L

    /**
     * Returns `(year, zeroBasedMonth)` of the billing period that contains [timestampMillis].
     * Exact inverse of [startOfMonth]..[endOfMonthInclusive].
     */
    fun monthForTimestamp(timestampMillis: Long, startDay: Int = DEFAULT_START_DAY): Pair<Int, Int> {
        val safe = sanitizeStartDay(startDay)
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val cy = cal.get(Calendar.YEAR)
        val cm = cal.get(Calendar.MONTH)
        val cd = cal.get(Calendar.DAY_OF_MONTH)
        val anchorDay = clampDayInCalendarMonth(cy, cm, safe)
        return if (safe >= NEXT_MONTH_RULE_THRESHOLD) {
            if (cd >= anchorDay) stepMonth(cy, cm, +1) else cy to cm
        } else {
            if (cd >= anchorDay) cy to cm else stepMonth(cy, cm, -1)
        }
    }

    fun isSameOrBefore(year: Int, month: Int, maxYear: Int, maxMonth: Int): Boolean =
        year < maxYear || (year == maxYear && month <= maxMonth)

    fun isBefore(year: Int, month: Int, otherYear: Int, otherMonth: Int): Boolean =
        year < otherYear || (year == otherYear && month < otherMonth)

    /** Enumerates day buckets in `(year, zeroBasedMonth)`, optionally capped at [upToInclusiveMillis]. */
    fun daysInMonth(
        year: Int,
        month: Int,
        startDay: Int = DEFAULT_START_DAY,
        upToInclusiveMillis: Long? = null
    ): List<BillingDayBucket> {
        val start = startOfMonth(year, month, startDay)
        val endExcl = endOfMonthExclusive(year, month, startDay)
        val hardCap = if (upToInclusiveMillis != null) {
            minOf(endExcl - 1L, upToInclusiveMillis)
        } else {
            endExcl - 1L
        }
        if (hardCap < start) return emptyList()

        val shortFmt = SimpleDateFormat("d", Locale.US)
        val fullFmt = SimpleDateFormat("dd MMM", Locale.US)
        val cal = Calendar.getInstance().apply { timeInMillis = start }
        val result = ArrayList<BillingDayBucket>(31)
        while (cal.timeInMillis <= hardCap) {
            val dayStart = cal.timeInMillis
            val dayNum = cal.get(Calendar.DAY_OF_MONTH)
            val date = cal.time
            val nextCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 1) }
            val dayEnd = nextCal.timeInMillis - 1L
            result.add(
                BillingDayBucket(
                    dayStartMillis = dayStart,
                    dayEndMillis = dayEnd,
                    dayOfMonth = dayNum,
                    shortLabel = shortFmt.format(date),
                    fullLabel = fullFmt.format(date)
                )
            )
            cal.timeInMillis = nextCal.timeInMillis
        }
        return result
    }

    /** Counts calendar days spanned by inclusive `[startMillis, endInclusiveMillis]`. */
    fun daysCountBetween(startMillis: Long, endInclusiveMillis: Long): Int {
        if (endInclusiveMillis < startMillis) return 0
        val cal = Calendar.getInstance().apply {
            timeInMillis = startMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        var count = 0
        while (cal.timeInMillis <= endInclusiveMillis) {
            count++
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        return count.coerceAtLeast(1)
    }

    /** Returns e.g. `"25 Nov – 24 Dec"` when `startDay != 1`, or `""` for standard calendar months. */
    fun formatCycleSpan(year: Int, month: Int, startDay: Int): String {
        val safe = sanitizeStartDay(startDay)
        if (safe == DEFAULT_START_DAY) return ""
        val start = startOfMonth(year, month, safe)
        val endIncl = endOfMonthInclusive(year, month, safe)
        val fmt = SimpleDateFormat("d MMM", Locale.US)
        return "${fmt.format(start)} – ${fmt.format(endIncl)}"
    }

    fun formatMonthLabel(year: Int, month: Int): String =
        SimpleDateFormat("MMMM yyyy", Locale.US).format(
            Calendar.getInstance().apply {
                clear()
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month)
                set(Calendar.DAY_OF_MONTH, 1)
            }.time
        )
}
