package app.metime.android.library

import android.content.Context
import app.metime.core.feed.TestPictureAddresses
import coil3.ComponentRegistry

/** Debug and benchmark builds: the sample library's bundled pictures (feature 002 R12). */
object BuildSamples {
    fun pictureComponents(context: Context): ComponentRegistry.Builder.() -> Unit =
        { add(SamplePictureFetcher.Factory(context.applicationContext)) }

    val testPictures: TestPictureAddresses = SamplePictureFetcher.testPictures
}
