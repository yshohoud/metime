package app.metime.core.fakes

import app.metime.core.AppCore
import app.metime.core.open.OpenResult
import kotlin.test.assertIs

/**
 * Watches the video [id] in the app's own player up to [position] seconds and pauses there, as the
 * viewer reports it. With [length], the player first reports that length twice, which confirms it
 * as the item's length.
 */
internal suspend fun AppCore.watch(
    id: String,
    position: Long,
    length: Long? = null,
) {
    val session = assertIs<OpenResult.Opened>(opener.open(id)).session
    session.shown()
    if (length != null) {
        session.playerMessage("""{"type":"ready","duration":$length}""")
        session.playerMessage("""{"type":"playing","position":0}""")
        session.playerMessage("""{"type":"position","position":${position / 2},"duration":$length}""")
        session.playerMessage("""{"type":"position","position":$position,"duration":$length}""")
    }
    session.playerMessage("""{"type":"paused","position":$position}""")
    session.close()
}
