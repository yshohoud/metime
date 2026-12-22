package app.metime.core.feed

import app.metime.core.library.model.ItemKind

/** Source key → icon (research.md R7; data-model.md SourceInfo.icon, SourceInfo.isKnown). */
object SourceCatalog {
    private val known =
        mapOf(
            "youtube" to SourceIcon.YOUTUBE,
            "tiktok" to SourceIcon.TIKTOK,
            "instagram" to SourceIcon.INSTAGRAM,
            "facebook" to SourceIcon.FACEBOOK,
            "x" to SourceIcon.X,
            "threads" to SourceIcon.THREADS,
            "spotify" to SourceIcon.SPOTIFY,
            "podcast" to SourceIcon.PODCAST,
            "rss" to SourceIcon.RSS,
            "web" to SourceIcon.WEB,
            "local_folder" to SourceIcon.YOUR_FILES,
            // Feature 007: albums from the user's music folders.
            "your_files" to SourceIcon.YOUR_FILES,
        )

    fun lookup(
        source: String,
        kind: ItemKind,
    ): SourceInfo {
        val icon = known[source.trim().lowercase()]
        return SourceInfo(key = source, icon = icon ?: genericFor(kind), isKnown = icon != null)
    }

    private fun genericFor(kind: ItemKind): SourceIcon =
        when (kind) {
            ItemKind.Video, ItemKind.Playlist -> SourceIcon.GENERIC_VIDEO
            ItemKind.PodcastEpisode, ItemKind.Show -> SourceIcon.GENERIC_PODCAST
            ItemKind.Article, ItemKind.Link -> SourceIcon.GENERIC_LINK
            ItemKind.LocalMedia, ItemKind.Album -> SourceIcon.GENERIC_FILE
            is ItemKind.Unknown -> SourceIcon.GENERIC
        }
}
