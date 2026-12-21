package app.metime.core.music

import java.text.Normalizer

internal actual fun composeUnicode(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
