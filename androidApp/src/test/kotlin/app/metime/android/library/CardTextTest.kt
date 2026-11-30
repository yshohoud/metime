package app.metime.android.library

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.core.feed.SourceIcon
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Every source icon the core can hand out has a name and a glyph (no crash on a new one). */
@RunWith(AndroidJUnit4::class)
class CardTextTest {
    @Test
    fun everySourceIconHasANameAndADrawable() {
        val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources
        SourceIcon.entries.forEach { icon ->
            assertTrue(icon.name, CardText.source(res, icon).isNotBlank())
            assertTrue(icon.name, CardText.sourceIcon(icon) != 0)
        }
    }
}
