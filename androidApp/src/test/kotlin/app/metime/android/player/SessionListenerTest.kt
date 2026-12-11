package app.metime.android.player

import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * The media session hears the player through [reportingCommands]: an event it doesn't hear leaves the
 * lock screen and notification behind (a playing episode shown loading at 0:00).
 */
@RunWith(AndroidJUnit4::class)
class SessionListenerTest {
    private val heard = mutableListOf<Pair<String, List<Any?>>>()
    private val session =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Player.Listener::class.java)) { _, method, args ->
            heard += method.name to args.orEmpty().toList()
            null
        } as Player.Listener

    private val playlist =
        Player.Commands
            .Builder()
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .build()

    @Test
    fun everyEventOfThePlayerReachesTheSession() {
        val wrapped = reportingCommands(session) { playlist }
        val events = Player.Listener::class.java.methods.filter { it.declaringClass == Player.Listener::class.java }
        events.forEach { it.invoke(wrapped, *it.parameterTypes.map(::anyOf).toTypedArray()) }
        assertEquals(events.map(Method::getName).sorted(), heard.map { it.first }.sorted())
    }

    @Test
    fun aChangeOfCommandsReportsThePlaylists() {
        reportingCommands(session) { playlist }.onAvailableCommandsChanged(Player.Commands.EMPTY)
        assertEquals(listOf("onAvailableCommandsChanged" to listOf<Any?>(playlist)), heard)
    }

    @Test
    fun playingAndItsPlaceReachTheSessionAsTheyAre() {
        val wrapped = reportingCommands(session) { playlist }
        wrapped.onIsPlayingChanged(true)
        wrapped.onPlaybackStateChanged(Player.STATE_READY)
        val expected =
            listOf(
                "onIsPlayingChanged" to listOf<Any?>(true),
                "onPlaybackStateChanged" to listOf<Any?>(Player.STATE_READY),
            )
        assertEquals(expected, heard)
    }

    private fun anyOf(type: Class<*>): Any? =
        when (type) {
            Boolean::class.javaPrimitiveType -> false
            Int::class.javaPrimitiveType -> 0
            Long::class.javaPrimitiveType -> 0L
            Float::class.javaPrimitiveType -> 0f
            Player.Commands::class.java -> Player.Commands.EMPTY
            else -> null
        }
}
