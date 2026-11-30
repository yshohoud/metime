@file:Suppress("UnusedParameter", "FunctionOnlyReturningConstant") // Mirrors the sample builds' API.

package app.metime.android.library

import android.content.Context
import app.metime.core.feed.TestPictureAddresses
import coil3.ComponentRegistry

/** Release builds: no sample pictures; pictures come only from each item's own address (R5). */
object BuildSamples {
    fun pictureComponents(context: Context): ComponentRegistry.Builder.() -> Unit = {}

    val testPictures: TestPictureAddresses? = null
}
