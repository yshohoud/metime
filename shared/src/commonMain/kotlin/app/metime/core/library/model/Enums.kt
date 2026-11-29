package app.metime.core.library.model

/**
 * Enumerated values stored as text (data-model.md Conventions). Each enum keeps an [Unknown]
 * case so a value written by a newer app version is preserved instead of failing.
 */
sealed interface StoredEnum {
    val raw: String
}

sealed interface ItemKind : StoredEnum {
    data object Video : ItemKind {
        override val raw = "video"
    }

    data object PodcastEpisode : ItemKind {
        override val raw = "podcast_episode"
    }

    data object Article : ItemKind {
        override val raw = "article"
    }

    data object Link : ItemKind {
        override val raw = "link"
    }

    data object LocalMedia : ItemKind {
        override val raw = "local_media"
    }

    data class Unknown(override val raw: String) : ItemKind

    companion object {
        private val known = listOf(Video, PodcastEpisode, Article, Link, LocalMedia)

        fun from(raw: String): ItemKind = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

sealed interface ItemState : StoredEnum {
    data object Unplayed : ItemState {
        override val raw = "unplayed"
    }

    data object InProgress : ItemState {
        override val raw = "in_progress"
    }

    data object Finished : ItemState {
        override val raw = "finished"
    }

    data class Unknown(override val raw: String) : ItemState

    companion object {
        private val known = listOf(Unplayed, InProgress, Finished)

        fun from(raw: String): ItemState = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

sealed interface Availability : StoredEnum {
    data object Available : Availability {
        override val raw = "available"
    }

    data object Unavailable : Availability {
        override val raw = "unavailable"
    }

    data class Unknown(override val raw: String) : Availability

    companion object {
        private val known = listOf(Available, Unavailable)

        fun from(raw: String): Availability = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

sealed interface EnrichmentStatus : StoredEnum {
    data object Pending : EnrichmentStatus {
        override val raw = "pending"
    }

    data object Done : EnrichmentStatus {
        override val raw = "done"
    }

    data object Failed : EnrichmentStatus {
        override val raw = "failed"
    }

    data class Unknown(override val raw: String) : EnrichmentStatus

    companion object {
        private val known = listOf(Pending, Done, Failed)

        fun from(raw: String): EnrichmentStatus = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

sealed interface EventType : StoredEnum {
    data object Saved : EventType {
        override val raw = "saved"
    }

    data object Opened : EventType {
        override val raw = "opened"
    }

    data object Finished : EventType {
        override val raw = "finished"
    }

    data object TimeSpent : EventType {
        override val raw = "time_spent"
    }

    data class Unknown(override val raw: String) : EventType

    companion object {
        private val known = listOf(Saved, Opened, Finished, TimeSpent)

        fun from(raw: String): EventType = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}
