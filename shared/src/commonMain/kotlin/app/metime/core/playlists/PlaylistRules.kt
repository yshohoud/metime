package app.metime.core.playlists

import app.metime.core.library.model.Validation

/** Feature 006 rules every app shares (data-model.md playlist.name, FR-001, FR-013). */
object PlaylistRules {
    /**
     * data-model.md playlist.name: 1–100 characters after trimming, counted as the database does.
     * Prefixed with the feature, like every playlist constant; a bare NAME_MAX would also collide with
     * a C macro (limits.h) in the iOS framework header, which then fails to build.
     */
    const val PLAYLIST_NAME_LIMIT = Validation.PLAYLIST_NAME_MAX

    /** FR-013. */
    const val PLAYLIST_ENTRY_LIMIT = 5_000

    sealed interface Name {
        data class Ok(
            val trimmed: String,
        ) : Name {
            override fun toString(): String = "Ok"
        }

        data object Empty : Name

        data object TooLong : Name

        data object Taken : Name
    }

    /**
     * Checks [name] against the live playlists' `(id, name)` pairs: unique ignoring case (FR-001).
     * [renaming] is the playlist being renamed, whose own name doesn't count.
     */
    fun checkName(
        name: String,
        live: List<Pair<String, String>>,
        renaming: String? = null,
    ): Name {
        // A NUL (pasted) is dropped: SQLite's length() stops at it, so it can't be stored (invariant 4).
        val trimmed = name.replace("\u0000", "").trim()
        val length = Validation.codePoints(trimmed)
        return when {
            length == 0 -> Name.Empty
            length > PLAYLIST_NAME_LIMIT -> Name.TooLong
            live.any { (id, other) -> id != renaming && sameName(other, trimmed) } -> Name.Taken
            else -> Name.Ok(trimmed)
        }
    }

    /** Names match ignoring case and surrounding spaces. */
    fun sameName(
        a: String,
        b: String,
    ): Boolean = a.trim().lowercase() == b.trim().lowercase()

    fun hasRoom(storedEntries: Long): Boolean = storedEntries < PLAYLIST_ENTRY_LIMIT

    fun hasRoom(storedEntries: Int): Boolean = hasRoom(storedEntries.toLong())
}
