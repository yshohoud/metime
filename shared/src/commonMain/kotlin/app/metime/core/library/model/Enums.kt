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

    /** A whole podcast or blog followed through its feed (feature 005, data-model.md content_item.kind). */
    data object Show : ItemKind {
        override val raw = "show"
    }

    /** A whole playlist on a video site, such as a YouTube playlist. It opens in the site's app. */
    data object Playlist : ItemKind {
        override val raw = "playlist"
    }

    /** A music album from the user's folders (feature 007, data-model.md content_item new kind). */
    data object Album : ItemKind {
        override val raw = "album"
    }

    data class Unknown(override val raw: String) : ItemKind

    companion object {
        private val known = listOf(Video, PodcastEpisode, Article, Link, LocalMedia, Show, Playlist, Album)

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

/** How the app an item was shared from was known (feature 003, data-model.md content_item.shared_from_basis). */
sealed interface SharingBasis : StoredEnum {
    /** The platform named the sharing app (Android). */
    data object Reported : SharingBasis {
        override val raw = "reported"
    }

    /** Worked out from the share's text or link. */
    data object Inferred : SharingBasis {
        override val raw = "inferred"
    }

    /** Nothing identified the sharing app. */
    data object Unidentified : SharingBasis {
        override val raw = "unknown"
    }

    data class Unknown(override val raw: String) : SharingBasis

    companion object {
        private val known = listOf(Reported, Inferred, Unidentified)

        fun from(raw: String): SharingBasis = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

/** Whether anyone can see an item without signing in (data-model.md content_item.visibility). */
sealed interface Visibility : StoredEnum {
    /** Its page shows it to a signed-out visitor. */
    data object Public : Visibility {
        override val raw = "public"
    }

    /** Its page asks a signed-out visitor to log in. */
    data object Private : Visibility {
        override val raw = "private"
    }

    data class Unknown(override val raw: String) : Visibility

    companion object {
        private val known = listOf(Public, Private)

        fun from(raw: String): Visibility = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}

/** What a queued lookup is for (feature 003, data-model.md details_lookup.purpose). */
sealed interface LookupPurpose : StoredEnum {
    /** Find the title, picture address, length and word count. */
    data object Details : LookupPurpose {
        override val raw = "details"
    }

    /** Download and keep the picture already found. */
    data object KeepPicture : LookupPurpose {
        override val raw = "keep_picture"
    }

    data class Unknown(override val raw: String) : LookupPurpose

    companion object {
        private val known = listOf(Details, KeepPicture)

        fun from(raw: String): LookupPurpose = known.firstOrNull { it.raw == raw } ?: Unknown(raw)
    }
}
