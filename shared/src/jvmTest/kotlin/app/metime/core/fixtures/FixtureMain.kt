package app.metime.core.fixtures

import app.metime.core.library.DefaultLibrarySchema
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * Entry point for `./gradlew :shared:generateFixtures` and `:shared:generateSampleLibrary`.
 *
 * `schema <dir>` writes `library-v{current schema version}.db` and refuses to overwrite an existing
 * fixture: each fixture must keep the version its name says, so the upgrade tests (T102) keep
 * testing real older libraries. `sample <dir>` writes the 10,000-item sample library.
 */
object FixtureMain {
    @JvmStatic
    fun main(args: Array<String>) =
        runBlocking {
            require(args.size == 2) { "usage: FixtureMain <schema|sample> <output dir>" }
            val dir = args[1].toPath()
            when (args[0]) {
                "schema" -> {
                    val target = dir / "library-v${DefaultLibrarySchema.version}.db"
                    check(!FileSystem.SYSTEM.exists(target)) {
                        "$target already exists. Fixtures are never regenerated; delete it deliberately if you must."
                    }
                    FixtureGenerator.generate(target, FixtureGenerator.V1_ITEMS)
                    println("Wrote $target")
                }
                "sample" -> {
                    val target = dir / "sample-library-10k.db"
                    FixtureGenerator.generateSample(target, System.currentTimeMillis())
                    println("Wrote $target")
                }
                else -> error("unknown fixture kind ${args[0]}")
            }
        }
}
