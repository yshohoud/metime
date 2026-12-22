package app.metime.core.fakes

import app.metime.core.open.OpenTestSupport
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The export reader tests rely on: history in the order it happened, and no silent ties. */
class AppViewTest {
    private val t = OpenTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    /** Instant.toString leaves out a zero fraction, so "…40Z" is later than "…40.500Z" read as text. */
    @Test
    fun eventsAreInTheOrderTheyHappenedToTheMillisecond() =
        runTest {
            t.start()
            val id = t.add()
            t.core.items.markFinished(id)
            t.advance("500ms")
            t.openShown(id).close()
            assertEquals(listOf("finished", "opened"), t.core.exported().eventTypes(id))
        }

    @Test
    fun eventsAtTheSameMomentFailLoudly() =
        runTest {
            t.start()
            val id = t.add()
            t.core.items.markFinished(id)
            t.openShown(id).close()
            assertFailsWith<IllegalStateException> { t.core.exported().events(id) }
        }
}
