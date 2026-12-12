package com.finmagic.data.sms

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Parses the date/time styles found in the SMS corpus (plan §8):
 *  "25-11-2024 03:14:00PM", "30-04-25 @11:55 PM", "18-05-25 @03:16 PM",
 *  "24-FEB-26", "26/12/2024 11:51", "05/03/2026 11:52", "05-DEC-24".
 * Two-digit years are pivoted to 20xx (corpus spans Nov 2024 → Aug 2026).
 */
object SmsDateParser {

    private val datePattern = Regex("""\b(\d{1,2}[-/.](?:\d{1,2}|[A-Za-z]{3})[-/.]\d{2,4})\b""")
    private val time12Pattern = Regex("""(?<!\d)(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([AaPp])\.?\s*[Mm]?\.?(?!\w)""")
    private val time24Pattern = Regex("""(?<![\d.:])([01]?\d|2[0-3]):([0-5]\d)(?::([0-5]\d))?(?![\d:])""")

    /** Parses the first date and explicit time found in [body]; null when either is absent. */
    fun parseFirst(body: String): Long? = parseAt(body, 0)

    /** Parses the date occurrence at/after [fromIndex] (requires an explicit time in [body]). */
    fun parseAt(body: String, fromIndex: Int): Long? {
        val normalized = body.replace('\u00A0', ' ')
        val dateMatch = datePattern.find(normalized, fromIndex) ?: return null
        return parseDateAndTime(normalized, dateMatch.groupValues[1])
    }

    fun parseDateAndTime(body: String, dateText: String): Long? {
        val dayMillis = parseDateOnly(dateText) ?: return null

        val cal = Calendar.getInstance()
        cal.timeInMillis = dayMillis

        val time12Match = time12Pattern.find(body)
        if (time12Match != null) {
            val hour12 = time12Match.groupValues[1].toIntOrNull() ?: return null
            val minute = time12Match.groupValues[2].toIntOrNull() ?: 0
            val second = time12Match.groupValues[3].toIntOrNull() ?: 0
            val meridiem = time12Match.groupValues[4].uppercase()
            if (hour12 !in 1..12 || minute !in 0..59 || second !in 0..59) return null
            cal.set(
                Calendar.HOUR_OF_DAY,
                if (meridiem == "PM" && hour12 != 12) hour12 + 12 else if (meridiem == "AM" && hour12 == 12) 0 else hour12
            )
            cal.set(Calendar.MINUTE, minute)
            cal.set(Calendar.SECOND, second)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }

        val time24Match = time24Pattern.find(body) ?: return null
        val hour24 = time24Match.groupValues[1].toIntOrNull() ?: return null
        val minute = time24Match.groupValues[2].toIntOrNull() ?: 0
        val second = time24Match.groupValues[3].toIntOrNull() ?: 0
        if (hour24 !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        cal.set(Calendar.HOUR_OF_DAY, hour24)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, second)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** Parses a date token (numeric or MMM month, 2-digit or 4-digit year) to local midnight millis. */
    fun parseDateOnly(dateText: String): Long? {
        val normalizedDate = try {
            BankSmsParser.normalizeDate(dateText)
        } catch (_: Exception) {
            return null
        }
        return dayMillisFromNormalized(normalizedDate)
    }

    /**
     * Resolves an SMS occurrence timestamp safely for chronological comparisons (such as
     * post-anchor card spend):
     * 1. When both date and explicit time exist in [body], returns that timestamp — preserving
     *    [fallbackTimestamp] if the SMS time lacks seconds and [fallbackTimestamp] arrived within
     *    2 minutes after it (avoids `:00` truncation excluding transactions in the same minute).
     * 2. When only a date exists (either from [customDateText] or [body]), returns
     *    [fallbackTimestamp] if it falls on the same local calendar day (avoids midnight rewinding
     *    earlier than same-day anchors), or the date at midnight otherwise.
     * 3. Falls back to [fallbackTimestamp] if no date can be parsed.
     */
    fun resolveOccurredAt(
        body: String,
        fallbackTimestamp: Long,
        customDateText: String? = null
    ): Long {
        val normalized = body.replace('\u00A0', ' ')
        val explicitDateTime = if (!customDateText.isNullOrBlank()) {
            parseDateAndTime(normalized, customDateText)
        } else {
            parseAt(normalized, 0)
        }
        if (explicitDateTime != null) {
            val lacksSeconds = (explicitDateTime / 1000L) % 60L == 0L
            val diff = fallbackTimestamp - explicitDateTime
            if (lacksSeconds && diff in 1L..120_000L) {
                return fallbackTimestamp
            }
            return explicitDateTime
        }

        val dateOnlyMillis = if (!customDateText.isNullOrBlank()) {
            parseDateOnly(customDateText)
        } else {
            datePattern.find(normalized)?.groupValues?.get(1)?.let { parseDateOnly(it) }
        }
        if (dateOnlyMillis != null) {
            val parsedCal = Calendar.getInstance().apply { timeInMillis = dateOnlyMillis }
            val fallbackCal = Calendar.getInstance().apply { timeInMillis = fallbackTimestamp }
            val sameDay = parsedCal.get(Calendar.YEAR) == fallbackCal.get(Calendar.YEAR) &&
                parsedCal.get(Calendar.DAY_OF_YEAR) == fallbackCal.get(Calendar.DAY_OF_YEAR)
            return if (sameDay) fallbackTimestamp else dateOnlyMillis
        }

        return fallbackTimestamp
    }

    /** Epoch for a normalized "dd/MM/yyyy" string at midnight. */
    fun dayMillisFromNormalized(normalizedDate: String): Long? = try {
        val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        sdf.isLenient = false
        sdf.parse(normalizedDate)?.time
    } catch (_: Exception) {
        null
    }
}
