package app.metime.android.player

import androidx.media3.common.Player
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * [listener] as the media session's player hands it on: every event passed on as it is, except that a
 * change of commands reports [commands] (the playlist's Next and Previous added, feature 006 T033).
 *
 * A proxy, not `Player.Listener by listener`: Kotlin's delegation skips the interface's Java default
 * methods, which is all of them, so the session heard nothing else and the lock screen showed a
 * playing episode as loading at 0:00. A proxy passes on every event, including ones Media3 adds later.
 */
internal fun reportingCommands(
    listener: Player.Listener,
    commands: () -> Player.Commands,
): Player.Listener =
    Proxy.newProxyInstance(
        Player.Listener::class.java.classLoader,
        arrayOf(Player.Listener::class.java),
    ) { proxy, method, args ->
        when {
            method.declaringClass == Any::class.java -> identity(proxy, method, args)
            isCommandsChange(method) -> listener.onAvailableCommandsChanged(commands())
            else -> passOn(listener, method, args)
        }
    } as Player.Listener

/**
 * `onAvailableCommandsChanged`, the one event with just the commands: told by its parameter, not its
 * name, which R8 may change in a release build.
 */
private fun isCommandsChange(method: Method): Boolean =
    method.parameterTypes.singleOrNull() == Player.Commands::class.java

/** The wrapper is its own: equal only to itself, as the player's listener set expects. */
private fun identity(
    proxy: Any,
    method: Method,
    args: Array<out Any?>?,
): Any =
    when (method.name) {
        "equals" -> proxy === args?.firstOrNull()
        "hashCode" -> System.identityHashCode(proxy)
        else -> "SessionListener"
    }

private fun passOn(
    listener: Player.Listener,
    method: Method,
    args: Array<out Any?>?,
): Any? =
    try {
        @Suppress("SpreadOperator") // One event's few arguments.
        method.invoke(listener, *(args ?: emptyArray()))
    } catch (e: InvocationTargetException) {
        // The listener's own exception, not the reflection's wrapper around it.
        throw e.targetException
    }
