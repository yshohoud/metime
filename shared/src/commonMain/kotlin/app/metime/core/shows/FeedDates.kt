@file:Suppress("MagicNumber") // Calendar arithmetic, field positions and time-zone offsets are data.

package app.metime.core.shows

/**
 * Feed dates and lengths (data-model.md Validation): RFC 822 (RSS) and RFC 3339 (Atom) with the
 * common sloppy variants, and `itunes:duration`. Anything unreadable is null, never a guess.
 */
internal object FeedDates {
    private const val MILLIS_PER_SECOND = 1_000L
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3_600L
    private const val SECONDS_PER_DAY = 86_400L
    private const val MAX_DURATION_SECONDS = 7 * SECONDS_PER_DAY
    private const val TWO_DIGIT_PIVOT = 70
    private const val FIRST_YEAR = 1900
    private const val LAST_YEAR = 2200

    private val months =
        listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** Named zones feeds use; minutes east of UTC. */
    private val zones =
        mapOf(
            "gmt" to 0,
            "ut" to 0,
            "utc" to 0,
            "z" to 0,
            "edt" to -240,
            "est" to -300,
            "cdt" to -300,
            "cst" to -360,
            "mdt" to -360,
            "mst" to -420,
            "pdt" to -420,
            "pst" to -480,
            "bst" to 60,
            "cet" to 60,
            "cest" to 120,
            "eet" to 120,
            "eest" to 180,
            "ist" to 330,
            "jst" to 540,
            "aest" to 600,
            "aedt" to 660,
        )

    /** RFC 822/1123 ("Mon, 02 Jan 2006 15:04:05 -0700"), then RFC 3339, else null. */
    fun parse(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 100 } ?: return null
        return if (text.firstOrNull()?.isDigit() == true && text.length >= 10 && text[4] == '-') {
            rfc3339(text) ?: rfc822(text)
        } else {
            rfc822(text) ?: rfc3339(text)
        }
    }

    /** "2006-01-02T15:04:05.123+07:00", "2006-01-02 15:04:05Z", or a bare date (midnight UTC). */
    @Suppress("CyclomaticComplexMethod", "ReturnCount") // A date grammar: each field read is a check.
    fun rfc3339(text: String): Long? {
        if (text.length < 10) return null
        val year = text.substring(0, 4).toIntOrNull() ?: return null
        val month = text.substring(5, 7).toIntOrNull() ?: return null
        val day = text.substring(8, 10).toIntOrNull() ?: return null
        if (text[4] != '-' || text[7] != '-') return null
        if (text.length == 10) return epochMillis(year, month, day, 0, 0, 0, 0)
        val sep = text[10]
        if (sep != 'T' && sep != 't' && sep != ' ') return null
        val time = text.substring(11)
        val hour = time.take(2).toIntOrNull() ?: return null
        if (time.getOrNull(2) != ':') return null
        val minute = time.substring(3).take(2).toIntOrNull() ?: return null
        var rest = time.drop(5)
        var second = 0
        if (rest.startsWith(":")) {
            second = rest.drop(1).take(2).toIntOrNull() ?: return null
            rest = rest.drop(3)
        }
        if (rest.startsWith(".") || rest.startsWith(",")) rest = rest.drop(1).dropWhile { it.isDigit() }
        val offset = offset(rest.trim()) ?: return null
        return epochMillis(year, month, day, hour, minute, second, offset)
    }

    /** "Mon, 2 Jan 06 15:04 GMT" and friends: day name optional, seconds optional, 2- or 4-digit year. */
    @Suppress("CyclomaticComplexMethod", "ReturnCount") // A date grammar: each field read is a check.
    fun rfc822(text: String): Long? {
        val parts =
            text
                .replace(',', ' ')
                .split(' ', '\t')
                .filter { it.isNotEmpty() }
                .toMutableList()
        if (parts.firstOrNull()?.firstOrNull()?.isLetter() == true &&
            months.none { parts.first().lowercase().startsWith(it) }
        ) {
            parts.removeAt(0) // The day name.
        }
        if (parts.size < 3) return null
        // "02 Jan 2006" or, from some generators, "Jan 02 2006".
        val (dayText, monthText) =
            if (parts[0].firstOrNull()?.isDigit() == true) parts[0] to parts[1] else parts[1] to parts[0]
        val day = dayText.toIntOrNull() ?: return null
        val month = months.indexOfFirst { monthText.lowercase().startsWith(it) } + 1
        if (month == 0) return null
        var year = parts[2].toIntOrNull() ?: return null
        if (parts[2].length <= 2) year += if (year < TWO_DIGIT_PIVOT) 2000 else FIRST_YEAR
        var hour = 0
        var minute = 0
        var second = 0
        var zone = 0
        if (parts.size > 3) {
            val clock = parts[3].split(':')
            hour = clock.getOrNull(0)?.toIntOrNull() ?: return null
            minute = clock.getOrNull(1)?.toIntOrNull() ?: return null
            second = clock.getOrNull(2)?.take(2)?.toIntOrNull() ?: 0
            zone = parts.getOrNull(4)?.let(::offset) ?: 0
        }
        return epochMillis(year, month, day, hour, minute, second, zone)
    }

    /** "+07:00", "-0700", "Z", "GMT", "EST"; minutes east of UTC. Empty means UTC. */
    @Suppress("ReturnCount") // Each form is checked in turn.
    private fun offset(text: String): Int? {
        if (text.isEmpty()) return 0
        zones[text.lowercase()]?.let { return it }
        val sign =
            when (text[0]) {
                '+' -> 1
                '-' -> -1
                else -> return null
            }
        val digits = text.drop(1).replace(":", "")
        if (digits.length != 4 && digits.length != 2) return null
        val hours = digits.take(2).toIntOrNull() ?: return null
        val minutes = if (digits.length == 4) digits.drop(2).toIntOrNull() ?: return null else 0
        return sign * (hours * 60 + minutes)
    }

    @Suppress("LongParameterList") // The fields of a date and time.
    private fun epochMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        offsetMinutes: Int,
    ): Long? {
        if (year !in FIRST_YEAR..LAST_YEAR || month !in 1..12 || day !in 1..daysIn(year, month)) return null
        if (hour !in 0..24 || minute !in 0..59 || second !in 0..60) return null
        val days = daysFromCivil(year, month, day)
        val seconds =
            days * SECONDS_PER_DAY + hour * SECONDS_PER_HOUR + minute * SECONDS_PER_MINUTE + minOf(second, 59) -
                offsetMinutes * SECONDS_PER_MINUTE
        return seconds * MILLIS_PER_SECOND
    }

    private fun isLeap(year: Int) = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

    private fun daysIn(
        year: Int,
        month: Int,
    ): Int =
        when (month) {
            2 -> if (isLeap(year)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }

    /** Days since 1970-01-01 (Howard Hinnant's algorithm). */
    private fun daysFromCivil(
        year: Int,
        month: Int,
        day: Int,
    ): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    /** "2006-01-02" for a time in epoch milliseconds (UTC): an untitled item's title. */
    fun isoDate(epochMillis: Long): String {
        val days = epochMillis.floorDiv(SECONDS_PER_DAY * MILLIS_PER_SECOND)
        val z = days + 719_468
        val era = z.floorDiv(146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = if (mp < 10) mp + 3 else mp - 9
        val year = yoe + era * 400 + if (month <= 2) 1 else 0
        return "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    }

    /** `itunes:duration`: "3600", "3600.5", "45:30" or "1:02:03"; at most 7 days, else null. */
    fun duration(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 20 } ?: return null
        val parts = text.split(':')
        if (parts.size > 3) return null
        var total = 0L
        for ((index, part) in parts.withIndex()) {
            val whole = if (index == parts.lastIndex) part.substringBefore('.') else part
            val value = whole.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            if (index > 0 && value >= SECONDS_PER_MINUTE) return null
            total = total * SECONDS_PER_MINUTE + value
        }
        return total.takeIf { it in 1..MAX_DURATION_SECONDS }
    }
}
