package app.metime.android.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashHoldTest {
    private var now = 10_000L
    private val hold = SplashHold { now }

    @Test
    fun staysOneSecondAfterStartupFinishes() {
        assertTrue(hold.keeps(SplashStage.Starting))
        now += 5_000
        assertTrue("a slow start doesn't use up the hold", hold.keeps(SplashStage.Ready))
        now += 999
        assertTrue(hold.keeps(SplashStage.Ready))
        now += 1
        assertFalse(hold.keeps(SplashStage.Ready))
    }

    @Test
    fun holdsOnlyOnce() {
        hold.keeps(SplashStage.Ready)
        now += 1_000
        assertFalse(hold.keeps(SplashStage.Ready))
        assertTrue("a restart still covers the blank screen", hold.keeps(SplashStage.Starting))
        assertFalse(hold.keeps(SplashStage.Ready))
    }

    @Test
    fun neverHoldsBackAMessage() {
        assertTrue(hold.keeps(SplashStage.Starting))
        assertFalse(hold.keeps(SplashStage.Message))
        assertFalse("nor waits after Try again", hold.keeps(SplashStage.Ready))
    }
}
