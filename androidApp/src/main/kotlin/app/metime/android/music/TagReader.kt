package app.metime.android.music

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MetadataRetriever
import app.metime.core.music.CoverBytes
import app.metime.core.music.CoverCandidate
import app.metime.core.music.TrackTags
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** A file's tags and embedded picture (research R6); [tags] is null when it couldn't be read. */
internal class ReadTags(
    val tags: TrackTags?,
    val picture: ByteArray?,
) {
    override fun toString(): String = "ReadTags(read=${tags != null})"
}

/**
 * Reads a music file's tags with Media3's MetadataRetriever (research R6), keeping only the fields
 * an album needs, through [MediaMetadata.Builder.populateFromMetadata]: nothing else in the file
 * (purchase account, personal notes) is ever copied out, kept or logged (FR-016, Constitution X).
 * Media3's unstable API is confined to this file. Runs on a background thread.
 */
@OptIn(UnstableApi::class)
internal class TagReader(
    private val context: Context,
) {
    fun read(uri: Uri): ReadTags {
        val retriever = MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build()
        return try {
            val groups = retriever.retrieveTrackGroups().get(MUSIC_READ_SECONDS, TimeUnit.SECONDS)
            val duration = retriever.retrieveDurationUs().get(MUSIC_READ_SECONDS, TimeUnit.SECONDS)
            val builder = MediaMetadata.Builder()
            for (g in 0 until groups.length) {
                val group = groups[g]
                for (f in 0 until group.length) group.getFormat(f).metadata?.let(builder::populateFromMetadata)
            }
            val meta = builder.build()
            ReadTags(tags(meta, duration), meta.artworkData)
        } catch (e: ExecutionException) {
            Log.w(TAG, "Tags unreadable: ${e.cause?.let { it::class.simpleName }}")
            ReadTags(null, null)
        } catch (_: TimeoutException) {
            Log.w(TAG, "Tags took too long")
            ReadTags(null, null)
        } finally {
            retriever.close()
        }
    }

    private fun tags(
        meta: MediaMetadata,
        durationUs: Long?,
    ): TrackTags {
        val year = meta.recordingYear ?: meta.releaseYear
        val month = if (meta.recordingYear != null) meta.recordingMonth else meta.releaseMonth
        val day = if (meta.recordingYear != null) meta.recordingDay else meta.releaseDay
        val date =
            year?.let {
                buildString {
                    append(it.toString().padStart(YEAR_DIGITS, '0'))
                    if (month != null) {
                        append('-').append(month.toString().padStart(2, '0'))
                        if (day != null) append('-').append(day.toString().padStart(2, '0'))
                    }
                }
            }
        return TrackTags(
            title = meta.title?.toString(),
            artist = meta.artist?.toString(),
            album = meta.albumTitle?.toString(),
            albumArtist = meta.albumArtist?.toString(),
            trackNumber = meta.trackNumber?.toString(),
            discNumber = meta.discNumber?.toString(),
            date = date,
            genre = meta.genre?.toString(),
            durationMillis = durationUs?.takeIf { it > 0 }?.div(MICROS_PER_MILLI),
        )
    }

    companion object {
        private const val TAG = "MusicTags"
        private const val MUSIC_READ_SECONDS = 20L
        private const val YEAR_DIGITS = 4
        private const val MICROS_PER_MILLI = 1_000L
    }
}

/**
 * Covers reduced to a JPEG of at most [MUSIC_COVER_PX] in the core's cover folder (research R6);
 * the core keeps the one it wants and deletes the files.
 */
internal class CoverWriter(
    private val resolver: ContentResolver,
    private val directory: File,
) {
    fun fromBytes(embedded: ByteArray): CoverCandidate? {
        val bytes = CoverBytes.usable(embedded) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight) }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return write(bitmap, maxOf(bounds.outWidth, bounds.outHeight))
    }

    fun fromDocument(uri: Uri): CoverCandidate? =
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight) }
            val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            bitmap?.let { write(it, maxOf(bounds.outWidth, bounds.outHeight)) }
        } catch (_: FileNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }

    /** [side]: the picture's long side before it was reduced, so the core knows how sharp it is. */
    private fun write(
        bitmap: Bitmap,
        side: Int,
    ): CoverCandidate? {
        val scaled = scaled(bitmap)
        return try {
            directory.mkdirs()
            val file = File(directory, "${UUID.randomUUID()}.jpg")
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, MUSIC_COVER_QUALITY, it) }
            CoverCandidate(file.path, side)
        } catch (_: IOException) {
            null
        } finally {
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
    }

    private fun scaled(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MUSIC_COVER_PX) return bitmap
        val factor = MUSIC_COVER_PX.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * factor).toInt(),
            (bitmap.height * factor).toInt(),
            true,
        )
    }

    private fun sample(
        width: Int,
        height: Int,
    ): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= MUSIC_COVER_PX) sample *= 2
        return sample
    }

    companion object {
        const val MUSIC_COVER_PX = 1_024
        private const val MUSIC_COVER_QUALITY = 88
    }
}
