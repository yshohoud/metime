package app.metime.core.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Feature 007 T011 (research R8): tag text is untrusted; it's cleaned before it's kept or shown. */
class TagTextTest {
    @Test
    fun textIsTrimmedAndItsSpacesCollapsed() {
        assertEquals("Quiet Hours", TagText.clean("  Quiet \t  Hours \n"))
    }

    @Test
    fun decomposedAccentsAreComposed() {
        // "é" written as e + combining acute: the same album as the composed form.
        assertEquals("Beyonc\u00e9", TagText.clean("Beyonce\u0301"))
    }

    @Test
    fun controlAndDirectionOverrideCharactersAreRemoved() {
        assertEquals("abc", TagText.clean("a\u0000b\u0007c"))
        assertEquals("evil.mp3", TagText.clean("\u202Eevil\u202C.mp3"))
        assertEquals("ok", TagText.clean("\uFEFFok\u2066\u2069"))
    }

    @Test
    fun rightToLeftTextIsKept() {
        assertEquals(
            "\u0623\u0645 \u0643\u0644\u062B\u0648\u0645",
            TagText.clean(" \u0623\u0645 \u0643\u0644\u062B\u0648\u0645 "),
        )
    }

    @Test
    fun emptyAfterCleaningIsMissing() {
        assertNull(TagText.clean(null))
        assertNull(TagText.clean(""))
        assertNull(TagText.clean(" \u0000 \u202E "))
    }

    @Test
    fun longTextIsCutWithoutSplittingACharacter() {
        assertEquals(TagText.MUSIC_TEXT_MAX, TagText.clean("a".repeat(600))!!.length)
        // An emoji is two UTF-16 units: it isn't cut in half at the limit.
        val cut = TagText.clean("a".repeat(TagText.MUSIC_TEXT_MAX - 1) + "\uD83C\uDFB5")!!
        assertEquals("a".repeat(TagText.MUSIC_TEXT_MAX - 1), cut)
    }
}
