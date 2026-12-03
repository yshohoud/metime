package app.metime.android.open

import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.android.shell.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** T055 (research R11, FR-022 of feature 001): Erase removes what the YouTube player kept. */
@RunWith(AndroidJUnit4::class)
class EraseWebDataTest {
    @Before
    fun setUp() = TestApp.freshInstall()

    @After
    fun tearDown() = TestApp.freshInstall()

    @Test
    fun eraseRemovesThePlayersCookies() {
        val cookies = CookieManager.getInstance()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            cookies.setAcceptCookie(true)
            cookies.setCookie(SITE, "VISITOR_INFO1_LIVE=abc")
            cookies.flush()
        }
        assertNotNull(cookies.getCookie(SITE))
        runBlocking { TestApp.app.eraseAll().await() }
        assertNull(cookies.getCookie(SITE))
    }

    private companion object {
        const val SITE = "https://www.youtube-nocookie.com"
    }
}
