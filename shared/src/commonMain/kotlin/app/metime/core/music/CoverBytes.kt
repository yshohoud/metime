package app.metime.core.music

/**
 * Checks an embedded cover's bytes before they're decoded (research R6). Some tagging tools wrote
 * an ID3v2.2-style picture frame ("PNG"/"JPG" with no description) into a v2.3 tag, so readers take
 * the picture's first bytes, up to its first zero byte, as the description: those bytes are put
 * back. Anything that isn't a known picture is refused rather than handed to a decoder that might
 * read it as something else (noise shown as a cover).
 */
object CoverBytes {
    private val PNG = hex("89504E470D0A1A0A")
    private val JPEG = hex("FFD8FF")
    private val GIF = "GIF8".encodeToByteArray()
    private val RIFF = "RIFF".encodeToByteArray()
    private val WEBP = "WEBP".encodeToByteArray()
    private val BMP = "BM".encodeToByteArray()

    /** The rest of a PNG whose signature and first length byte were taken as the description. */
    private val PNG_CUT = hex("00000D") + "IHDR".encodeToByteArray()
    private val JFIF = "JFIF".encodeToByteArray()
    private val EXIF = "Exif".encodeToByteArray()
    private const val WEBP_AT = 8
    private val APP0 = hex("E000")
    private val APP1 = hex("E100")
    private val ZERO = hex("00")

    fun usable(data: ByteArray): ByteArray? =
        when {
            data.startsWith(PNG) || data.startsWith(JPEG) || data.startsWith(GIF) -> data
            data.startsWith(RIFF) && data.startsWith(WEBP, WEBP_AT) -> data
            data.startsWith(BMP) -> data
            data.startsWith(PNG_CUT) -> PNG + ZERO + data
            data.startsWith(JFIF, 1) -> JPEG + APP0 + data
            data.startsWith(EXIF, 1) -> JPEG + APP1 + data
            else -> null
        }

    private fun ByteArray.startsWith(
        prefix: ByteArray,
        at: Int = 0,
    ): Boolean = size >= at + prefix.size && prefix.indices.all { this[at + it] == prefix[it] }

    private fun hex(digits: String) =
        ByteArray(digits.length / 2) {
            digits.substring(it * 2, it * 2 + 2).toInt(HEX).toByte()
        }

    private const val HEX = 16
}
