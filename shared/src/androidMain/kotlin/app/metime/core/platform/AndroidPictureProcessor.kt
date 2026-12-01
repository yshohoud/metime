package app.metime.core.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Kept pictures on Android (feature 003, FR-015b): reads the size first and refuses pictures over a
 * pixel limit, decodes downsampled, scales to the card size and encodes JPEG.
 */
class AndroidPictureProcessor : PictureProcessor {
    override fun cardJpeg(
        encoded: ByteArray,
        maxSide: Int,
    ): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) return null
        var sample = 1
        while (max(width, height) / (sample * 2) >= maxSide) sample *= 2
        val decoded =
            BitmapFactory.decodeByteArray(
                encoded,
                0,
                encoded.size,
                BitmapFactory.Options().apply {
                    inSampleSize =
                        sample
                },
            )
                ?: return null
        val scale = maxSide.toFloat() / max(decoded.width, decoded.height)
        val card =
            if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).roundToInt(),
                    (decoded.height * scale).roundToInt(),
                    true,
                )
            } else {
                decoded
            }
        return ByteArrayOutputStream().use { out ->
            card.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            if (card !== decoded) card.recycle()
            decoded.recycle()
            out.toByteArray()
        }
    }

    private companion object {
        /** Larger pictures are refused rather than decoded (Constitution X): 100 megapixels. */
        const val MAX_PIXELS = 100_000_000L
        const val QUALITY = 82
    }
}
