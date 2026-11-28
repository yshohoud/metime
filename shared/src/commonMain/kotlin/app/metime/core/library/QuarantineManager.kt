package app.metime.core.library

import app.metime.core.platform.PlatformServices
import okio.Path
import kotlin.time.Instant

/** Moves an unreadable library aside (T028). It is never deleted or modified (FR-010). */
internal class QuarantineManager(
    private val platform: PlatformServices,
) {
    data class Quarantined(
        val path: Path,
        val at: Instant,
    )

    fun quarantine(db: Path): Quarantined {
        val fs = platform.fileSystem
        val locations = platform.locations
        fs.createDirectories(locations.quarantineDir)
        val at = platform.clock.now()
        val target = locations.quarantineDir / "library-${at.toEpochMilliseconds()}.db"
        val sources = locations.databaseFiles(db)
        val targets = locations.databaseFiles(target)
        sources.zip(targets).forEach { (from, to) -> if (fs.exists(from)) fs.atomicMove(from, to) }
        return Quarantined(target, at)
    }
}
