package app.metime.android.music

import android.content.res.Resources
import app.metime.android.R
import app.metime.core.music.AlbumTrack
import app.metime.core.music.ArtistKind
import app.metime.core.music.ReleaseDate
import java.text.DateFormat
import java.util.Calendar
import java.util.Locale

/** How music reads in the user's language (feature 007 FR-014): placeholders, never file names. */
object MusicText {
    fun albumTitle(
        res: Resources,
        title: String?,
    ): String = title ?: res.getString(R.string.album_unknown)

    fun artist(
        res: Resources,
        artist: String?,
        kind: ArtistKind,
    ): String =
        when {
            artist != null && kind == ArtistKind.Tag -> artist
            kind == ArtistKind.Various -> res.getString(R.string.artist_various)
            else -> res.getString(R.string.artist_unknown)
        }

    fun trackTitle(
        res: Resources,
        track: AlbumTrack,
    ): String =
        track.title
            ?: track.trackNumber?.let { res.getString(R.string.track_number, it) }
            ?: res.getString(R.string.track_untitled)

    /** "1987", "January 2005" or "25 January 2005", as precise as the tags were. */
    fun releaseDate(
        date: ReleaseDate,
        locale: Locale = Locale.getDefault(),
    ): String {
        val month = date.month ?: return date.year.toString()
        val calendar =
            Calendar.getInstance().apply {
                clear()
                set(date.year, month - 1, date.day ?: 1)
            }
        if (date.day != null) return DateFormat.getDateInstance(DateFormat.LONG, locale).format(calendar.time)
        val pattern =
            android.text.format.DateFormat
                .getBestDateTimePattern(locale, "MMMMyyyy")
        return java.text.SimpleDateFormat(pattern, locale).format(calendar.time)
    }

    /** "3:45" or "1:02:03". */
    fun duration(seconds: Long): String {
        val h = seconds / SECONDS_PER_HOUR
        val m = (seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val s = seconds % SECONDS_PER_MINUTE
        return if (h > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", m, s)
        }
    }

    private const val SECONDS_PER_HOUR = 3_600L
    private const val SECONDS_PER_MINUTE = 60L
}
