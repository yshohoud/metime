package app.metime.core.playlists

/**
 * Which entry plays (research R3). Pure: the play-through gives it the visible entries in order and
 * a way to tell an entry that can't be opened (worked out only for the entries it looks at).
 */
internal object PlaylistQueue {
    /** Previous within this many seconds of an item's start goes back an entry (FR-043). */
    const val RESTART_WITHIN_SECONDS = 5L

    data class Entry(
        val id: String,
        val position: Long,
        val isFinished: Boolean,
    )

    sealed interface Start {
        /** Play entries[index]; [fromBeginning] includes finished entries from here on. */
        data class At(
            val index: Int,
            val fromBeginning: Boolean,
        ) : Start

        data object Empty : Start

        data object AllFinished : Start

        data object NothingPlayable : Start
    }

    sealed interface Back {
        data class To(
            val index: Int,
        ) : Back

        data object Restart : Back
    }

    /**
     * Where Play starts (FR-040): the tapped entry; or from the first entry with
     * [fromBeginning]; or the resume place (`entryId to fromStart`); or the first unfinished entry.
     */
    fun start(
        entries: List<Entry>,
        fromEntryId: String?,
        fromBeginning: Boolean,
        resume: Pair<String?, Boolean>?,
        isUnavailable: (Entry) -> Boolean,
    ): Start {
        if (entries.isEmpty()) return Start.Empty
        val tapped = indexOf(entries, fromEntryId)
        val at =
            when {
                tapped != null ->
                    firstFrom(
                        entries,
                        tapped,
                        includeFinished = true,
                        isUnavailable,
                    )?.let { Start.At(it, fromBeginning) }
                fromBeginning ->
                    firstFrom(
                        entries,
                        0,
                        includeFinished = true,
                        isUnavailable,
                    )?.let { Start.At(it, true) }
                else ->
                    resumed(entries, resume, isUnavailable)
                        ?: firstFrom(entries, 0, includeFinished = false, isUnavailable)?.let { Start.At(it, false) }
            }
        return at ?: noStart(entries, isUnavailable)
    }

    private fun indexOf(
        entries: List<Entry>,
        id: String?,
    ): Int? = id?.let { wanted -> entries.indexOfFirst { it.id == wanted } }?.takeIf { it >= 0 }

    /** From the resume place on, finished entries included if that play-through was from the beginning. */
    private fun resumed(
        entries: List<Entry>,
        resume: Pair<String?, Boolean>?,
        isUnavailable: (Entry) -> Boolean,
    ): Start.At? {
        val (resumeId, fromStart) = resume ?: return null
        val index = indexOf(entries, resumeId) ?: return null
        return firstFrom(entries, index, includeFinished = fromStart, isUnavailable)?.let { Start.At(it, fromStart) }
    }

    private fun noStart(
        entries: List<Entry>,
        isUnavailable: (Entry) -> Boolean,
    ): Start =
        when {
            entries.isEmpty() -> Start.Empty
            entries.all { it.isFinished || isUnavailable(it) } && entries.any { it.isFinished } -> Start.AllFinished
            else -> Start.NothingPlayable
        }

    private fun firstFrom(
        entries: List<Entry>,
        from: Int,
        includeFinished: Boolean,
        isUnavailable: (Entry) -> Boolean,
    ): Int? = (from..entries.lastIndex).firstOrNull { playable(entries[it], includeFinished, isUnavailable) }

    private fun playable(
        entry: Entry,
        includeFinished: Boolean,
        isUnavailable: (Entry) -> Boolean,
    ): Boolean = (includeFinished || !entry.isFinished) && !isUnavailable(entry)

    /** The entry after the one at [afterPosition], skipping finished ones unless [fromBeginning]; null at the end. */
    fun next(
        entries: List<Entry>,
        afterPosition: Long,
        fromBeginning: Boolean,
        isUnavailable: (Entry) -> Boolean,
    ): Int? =
        entries.indices.firstOrNull {
            entries[it].position > afterPosition &&
                playable(entries[it], fromBeginning, isUnavailable)
        }

    /** As [next], when the playing entry was removed and the ones after it moved up into [removedPosition]. */
    fun nextAfterRemoved(
        entries: List<Entry>,
        removedPosition: Long,
        fromBeginning: Boolean,
        isUnavailable: (Entry) -> Boolean,
    ): Int? = next(entries, removedPosition - 1, fromBeginning, isUnavailable)

    /** Previous (FR-043): back an entry within the first seconds, else the same entry from the start. */
    fun previous(
        entries: List<Entry>,
        currentPosition: Long,
        positionSeconds: Long,
        isUnavailable: (Entry) -> Boolean,
    ): Back {
        if (positionSeconds > RESTART_WITHIN_SECONDS) return Back.Restart
        val before =
            entries.indices.lastOrNull {
                entries[it].position < currentPosition &&
                    !isUnavailable(
                        entries[it],
                    )
            }
        return before?.let { Back.To(it) } ?: Back.Restart
    }
}
