package app.metime.core.music

import platform.Foundation.NSString
import platform.Foundation.precomposedStringWithCanonicalMapping

@Suppress("CAST_NEVER_SUCCEEDS") // Kotlin strings bridge to NSString on Apple platforms.
internal actual fun composeUnicode(text: String): String =
    (text as NSString).precomposedStringWithCanonicalMapping()
