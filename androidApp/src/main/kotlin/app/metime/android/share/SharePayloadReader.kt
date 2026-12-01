package app.metime.android.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import app.metime.core.capture.SharePayload
import app.metime.core.capture.SharedPreview
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Turns an `ACTION_SEND` intent into a [SharePayload] (contracts/share-entry.md). It reads and
 * decides nothing else: the core parses everything, which is untrusted (Constitution X).
 */
object SharePayloadReader {
    private const val TAG = "MeTime"

    /** The largest preview picture read from the sharing app; bigger ones are skipped. */
    private const val PREVIEW_MAX_BYTES = 10 * 1024 * 1024

    fun read(
        context: Context,
        intent: Intent,
    ): SharePayload {
        val title = intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString()
        return SharePayload(
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
            preview =
                previewImage(context, intent)?.let { SharedPreview(title, it) }
                    ?: title?.let { SharedPreview(it, null) },
        )
    }

    /**
     * The picture the sharing app shows in the share sheet (research.md R6a): an image in the
     * intent's clip data, readable under the share's temporary grant. Null when there isn't one or
     * it can't be read.
     */
    private fun previewImage(
        context: Context,
        intent: Intent,
    ): ByteArray? {
        val clip = intent.clipData ?: return null
        // Everything here talks to another app's provider, which may fail in any of these ways;
        // a preview is optional, so each just means "no preview" (batch 3 review M7).
        return try {
            val resolver = context.contentResolver
            val uri: Uri =
                (0 until clip.itemCount)
                    .mapNotNull { clip.getItemAt(it).uri }
                    .firstOrNull { resolver.getType(it)?.startsWith("image/") == true }
                    ?: return null
            resolver.openInputStream(uri)?.use { stream ->
                val bytes = stream.readNBytes(PREVIEW_MAX_BYTES + 1)
                bytes.takeIf { it.size <= PREVIEW_MAX_BYTES }
            }
        } catch (e: SecurityException) {
            noPreview(e)
        } catch (e: FileNotFoundException) {
            noPreview(e)
        } catch (e: IOException) {
            noPreview(e)
        } catch (e: IllegalArgumentException) {
            noPreview(e)
        } catch (e: IllegalStateException) {
            noPreview(e)
        }
    }

    private fun noPreview(e: Exception): ByteArray? {
        Log.i(TAG, "The sharing app's preview couldn't be read (${e::class.simpleName})")
        return null
    }
}
