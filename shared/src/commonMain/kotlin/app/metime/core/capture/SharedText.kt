package app.metime.core.capture

import app.metime.core.library.model.Validation

/** An item's shared text across several shares (FR-003, research.md R5). */
internal object SharedText {
    /** [old] followed by [new], separated, not repeating text already there, within the limit. */
    fun merge(
        old: String?,
        new: String?,
    ): String? =
        when {
            new == null -> old
            old == null -> new
            new in old -> old
            else -> ShareParser.limit("$old\n\n$new", Validation.SHARED_TEXT_MAX).trimEnd()
        }
}
