package app.metime.core.library

import app.metime.core.platform.PlatformServices
import okio.Path
import kotlin.time.Instant

/**
 * Moves an unreadable library aside (T028, research.md R4). It is never deleted or modified
 * (FR-010). Names are unique, so one quarantine never overwrites another.
 */
internal class QuarantineManager(
    private val platform: PlatformServices,
) {
    data class Quarantined(
        val path: Path,
        val at: Instant,
    )

    /** Picks a fresh quarantine path without moving anything yet. */
    fun reserve(): Quarantined {
        val fs = platform.fileSystem
        val dir = platform.locations.quarantineDir
        fs.createDirectories(dir)
        val at = platform.clock.now()
        val base = "library-${at.toEpochMilliseconds()}"
        var candidate = dir / "$base.db"
        var n = 1
        while (platform.locations.databaseFiles(candidate).any { fs.exists(it) }) {
            candidate = dir / "$base-$n.db"
            n++
        }
        return Quarantined(candidate, at)
    }

    /** Moves [db] and whichever of its side files exist to [target]. Safe to call again after a crash. */
    fun moveInto(
        db: Path,
        target: Path,
    ) {
        val fs = platform.fileSystem
        val sources = platform.locations.databaseFiles(db)
        val targets = platform.locations.databaseFiles(target)
        // Side files first and the main file last: "the quarantined file exists" means the move finished.
        sources.zip(targets).reversed().forEach { (from, to) ->
            if (fs.exists(from) &&
                !fs.exists(to)
            ) {
                fs.atomicMove(from, to)
            }
        }
    }

    fun quarantine(db: Path): Quarantined = reserve().also { moveInto(db, it.path) }

    /**
     * A `-wal` or `-shm` with no database next to it (left by a crash between moves) is moved
     * aside, so SQLite never replays an old log into a new library.
     */
    fun moveStraySidecars(db: Path) {
        val fs = platform.fileSystem
        val sidecars =
            platform.locations
                .databaseFiles(db)
                .drop(1)
                .filter { fs.exists(it) }
        if (fs.exists(db) || sidecars.isEmpty()) return
        val target = reserve().path
        val pairs =
            platform.locations
                .databaseFiles(db)
                .zip(platform.locations.databaseFiles(target))
                .drop(1)
        pairs.forEach { (from, to) ->
            if (fs.exists(from)) fs.atomicMove(from, to)
        }
    }
}
