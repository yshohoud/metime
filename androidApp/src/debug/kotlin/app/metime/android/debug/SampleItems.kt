package app.metime.android.debug

import android.database.SQLException
import app.metime.android.MeTimeApplication
import app.metime.core.feed.NewItem
import app.metime.core.library.model.ItemKind
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Debug menu "Add sample item" (feature 002 T017): adds one item through the core while the
 * Library is open, to check it appears at the top without moving what's on screen (FR-004).
 */
internal object SampleItems {
    private val counter = AtomicInteger()

    private val samples =
        listOf(
            Triple(ItemKind.Video, "youtube", "Debug sample: a new video"),
            Triple(ItemKind.PodcastEpisode, "podcast", "Debug sample: a new episode"),
            Triple(ItemKind.Article, "web", "Debug sample: a new article"),
            Triple(ItemKind.Link, "threads", "Debug sample: a new link"),
        )

    fun next(): NewItem {
        val n = counter.getAndIncrement()
        val (kind, source, title) = samples[n % samples.size]
        return NewItem(
            kind = kind,
            source = source,
            url = "https://example.com/debug/${UUID.randomUUID()}",
            title = title,
            thumbnailUrl = "metime-sample://p${(n % PICTURES + 1).toString().padStart(2, '0')}",
            durationSeconds = if (kind == ItemKind.Video || kind == ItemKind.PodcastEpisode) DURATION else null,
        )
    }

    private const val PICTURES = 24
    private const val DURATION = 540L
}

internal fun addSampleItem(app: MeTimeApplication) {
    app.appScope.launch {
        val core = app.session.value.core
        if (!core.isLibraryOpen) {
            DebugResults.show("Debug action failed", "The library isn't open.")
            return@launch
        }
        try {
            core.items.add(SampleItems.next())
        } catch (e: IllegalArgumentException) {
            report(e)
        } catch (e: IllegalStateException) {
            // The core restarted between the check and the call.
            report(e)
        } catch (e: SQLException) {
            report(e)
        }
    }
}

private fun report(error: Exception) =
    DebugResults.show(
        "Debug action failed",
        error.message ?: error::class.simpleName.orEmpty(),
    )
