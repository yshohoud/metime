package app.metime.core.fixtures

import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

/** Entry point for `./gradlew :shared:generateFixtures` and `:shared:generateSampleLibrary`. */
object FixtureMain {
    @JvmStatic
    fun main(args: Array<String>) =
        runBlocking {
            require(args.size == 2) { "usage: FixtureMain <v1|sample> <output.db>" }
            val items = if (args[0] == "v1") FixtureGenerator.V1_ITEMS else FixtureGenerator.SAMPLE_ITEMS
            FixtureGenerator.generate(args[1].toPath(), items)
            println("Wrote ${args[1]} ($items items)")
        }
}
