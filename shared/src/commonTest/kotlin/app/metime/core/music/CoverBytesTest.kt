package app.metime.core.music

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

/**
 * Embedded covers whose picture frame lost its first bytes (an ID3v2.2-style "PNG"/"JPG" picture
 * frame written into a v2.3 tag, so readers take the picture's opening bytes as its description)
 * are put back together; anything that isn't a known picture is refused, never guessed at
 * (a 13×73 "WBMP" of noise was shown for such covers).
 */
class CoverBytesTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private val pngSignature = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val ihdr = bytes(0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0xC8)

    @Test
    fun wholePicturesAreKeptAsTheyAre() {
        val png = pngSignature + ihdr
        assertContentEquals(png, CoverBytes.usable(png))
        val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00)
        assertContentEquals(jpeg, CoverBytes.usable(jpeg))
        val gif = "GIF89a".encodeToByteArray() + bytes(1, 0, 1, 0)
        assertContentEquals(gif, CoverBytes.usable(gif))
        val webp = "RIFF".encodeToByteArray() + bytes(0, 0, 0, 0) + "WEBP".encodeToByteArray()
        assertContentEquals(webp, CoverBytes.usable(webp))
    }

    @Test
    fun aPngThatLostItsSignatureIsPutBack() {
        // The reader took 89 50 4E 47 0D 0A 1A 0A 00 as the description and its terminator.
        val cut = ihdr.copyOfRange(1, ihdr.size)
        assertContentEquals(pngSignature + ihdr, CoverBytes.usable(cut))
    }

    @Test
    fun aJpegThatLostItsStartIsPutBack() {
        // FF D8 FF E0 taken as the description, 00 as its terminator.
        val cut = bytes(0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01)
        assertContentEquals(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00) + cut, CoverBytes.usable(cut))
        val exif = bytes(0x2A, 0x45, 0x78, 0x69, 0x66, 0x00, 0x00)
        assertContentEquals(bytes(0xFF, 0xD8, 0xFF, 0xE1, 0x00) + exif, CoverBytes.usable(exif))
    }

    @Test
    fun anythingElseIsRefused() {
        assertNull(CoverBytes.usable(ByteArray(0)))
        assertNull(CoverBytes.usable(bytes(0x00, 0x00, 0x0D, 0x49, 0x00, 0x00)))
        assertNull(CoverBytes.usable("not a picture at all".encodeToByteArray()))
    }
}
