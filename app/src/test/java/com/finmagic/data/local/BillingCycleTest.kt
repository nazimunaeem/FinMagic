package com.finmagic.data.local

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class BillingCycleTest {

    private fun calAt(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0, second: Int = 0, ms: Int = 0): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month, day, hour, minute, second)
            set(Calendar.MILLISECOND, ms)
        }.timeInMillis

    @Test
    fun startDay25_decemberStartsNov25AndEndsDec24_januaryStartsDec25() {
        val decStart = BillingCycle.startOfMonth(2026, Calendar.DECEMBER, startDay = 25)
        val decEndIncl = BillingCycle.endOfMonthInclusive(2026, Calendar.DECEMBER, startDay = 25)

        assertEquals(calAt(2026, Calendar.NOVEMBER, 25, 0, 0, 0, 0), decStart)
        assertEquals(calAt(2026, Calendar.DECEMBER, 24, 23, 59, 59, 999), decEndIncl)

        assertEquals(2026 to Calendar.NOVEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.NOVEMBER, 24, 23, 59), 25))
        assertEquals(2026 to Calendar.DECEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.NOVEMBER, 25, 0, 0), 25))
        assertEquals(2026 to Calendar.DECEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.DECEMBER, 24, 23, 59), 25))
        assertEquals(2027 to Calendar.JANUARY, BillingCycle.monthForTimestamp(calAt(2026, Calendar.DECEMBER, 25, 0, 0), 25))
        assertEquals("25 Nov – 24 Dec", BillingCycle.formatCycleSpan(2026, Calendar.DECEMBER, 25))
    }

    @Test
    fun startDay15_thresholdCounts15NovInDecemberAnd14NovInNovember() {
        assertEquals(2026 to Calendar.NOVEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.NOVEMBER, 14, 23, 59), 15))
        assertEquals(2026 to Calendar.DECEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.NOVEMBER, 15, 0, 0), 15))
        assertEquals(2026 to Calendar.DECEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.DECEMBER, 14, 23, 59), 15))
        assertEquals(2027 to Calendar.JANUARY, BillingCycle.monthForTimestamp(calAt(2026, Calendar.DECEMBER, 15, 0, 0), 15))
    }

    @Test
    fun startDay14_belowThresholdCounts14NovInNovemberAnd13NovInOctober() {
        assertEquals(2026 to Calendar.OCTOBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.NOVEMBER, 13, 23, 59), 14))
        assertEquals(2026 to Calendar.NOVEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.NOVEMBER, 14, 0, 0), 14))
        assertEquals(2026 to Calendar.NOVEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.DECEMBER, 13, 23, 59), 14))
        assertEquals(2026 to Calendar.DECEMBER, BillingCycle.monthForTimestamp(calAt(2026, Calendar.DECEMBER, 14, 0, 0), 14))
    }

    @Test
    fun startDay31_shortMonthsClampCleanlyWithZeroGapsOrOverlaps() {
        for (startDay in listOf(1, 14, 15, 25, 29, 30, 31)) {
            var y = 2024
            var m = Calendar.JANUARY
            repeat(36) {
                val s = BillingCycle.startOfMonth(y, m, startDay)
                val eIncl = BillingCycle.endOfMonthInclusive(y, m, startDay)
                val eExcl = BillingCycle.endOfMonthExclusive(y, m, startDay)
                val (ny, nm) = BillingCycle.stepMonth(y, m, +1)

                assertEquals("start <= endIncl failed for day=$startDay $y/$m", true, s <= eIncl)
                assertEquals("contiguous transition failed for day=$startDay $y/$m", BillingCycle.startOfMonth(ny, nm, startDay), eExcl)
                assertEquals(y to m, BillingCycle.monthForTimestamp(s, startDay))
                assertEquals(y to m, BillingCycle.monthForTimestamp(eIncl, startDay))
                assertEquals(ny to nm, BillingCycle.monthForTimestamp(eExcl, startDay))

                y = ny
                m = nm
            }
        }
    }

    @Test
    fun daysInMonth_withStartDay25_producesNov25ThroughDec24() {
        val buckets = BillingCycle.daysInMonth(2026, Calendar.DECEMBER, startDay = 25)
        assertEquals(30, buckets.size)
        assertEquals("25 Nov", buckets.first().fullLabel)
        assertEquals("24 Dec", buckets.last().fullLabel)

        val capped = BillingCycle.daysInMonth(
            2026,
            Calendar.DECEMBER,
            startDay = 25,
            upToInclusiveMillis = calAt(2026, Calendar.DECEMBER, 2, 15, 0)
        )
        assertEquals(8, capped.size) // 25..30 Nov (6 days) + 1..2 Dec (2 days)
        assertEquals("02 Dec", capped.last().fullLabel)
    }
}
