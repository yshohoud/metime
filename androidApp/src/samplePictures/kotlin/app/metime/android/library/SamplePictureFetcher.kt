package app.metime.android.library

import android.content.Context
import app.metime.core.feed.TestPictureAddresses
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import okio.buffer
import okio.source

/**
 * Debug and benchmark builds only (feature 002 research.md R12): resolves `metime-sample://<name>`
 * from the bundled sample pictures (assets/sample-pictures), so the sample library never touches
 * the network. Release builds don't contain this class or the pictures.
 */
class SamplePictureFetcher(
    private val context: Context,
    private val name: String,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val stream = context.assets.open("sample-pictures/$name.jpg")
        return SourceFetchResult(
            source = ImageSource(stream.source().buffer(), okio.FileSystem.SYSTEM),
            mimeType = "image/jpeg",
            dataSource = DataSource.DISK,
        )
    }

    class Factory(
        private val context: Context,
    ) : Fetcher.Factory<Uri> {
        override fun create(
            data: Uri,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? {
            if (data.scheme != SCHEME) return null
            val name = data.authority?.takeIf { NAME.matches(it) } ?: return null
            return SamplePictureFetcher(context, name)
        }
    }

    companion object {
        private const val SCHEME = "metime-sample"
        private val NAME = Regex("^p[0-9]{2}$")
        private val SAMPLE = Regex("^metime-sample://p[0-9]{2}$")

        /** The picture-test server runs on this device (androidTest). */
        private val LOCAL = Regex("^http://(127\\.0\\.0\\.1|localhost)(:[0-9]+)?/.*$")

        /** Debug builds keep sample and local test pictures as they are (feature 002 R12). */
        val testPictures = TestPictureAddresses { SAMPLE.matches(it) || LOCAL.matches(it) }
    }
}
