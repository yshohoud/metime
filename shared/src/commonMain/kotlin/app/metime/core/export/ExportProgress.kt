package app.metime.core.export

/** Progress of an export (contracts/shared-core-api.md, Export). */
sealed interface ExportProgress {
    data class Writing(
        val itemsWritten: Int,
        val totalItems: Int,
    ) : ExportProgress

    /**
     * Emitted only after the file is complete and renamed into place (FR-021). [path] is the file
     * to share. [skipped] counts rows a salvage export couldn't read or the format couldn't hold;
     * the apps tell the user (T147).
     */
    data class Completed(
        val path: String,
        val itemCount: Int,
        val skipped: Int = 0,
    ) : ExportProgress

    data class Failed(
        val reason: ExportFailure,
    ) : ExportProgress
}

enum class ExportFailure { NOT_ENOUGH_SPACE, LIBRARY_UNREADABLE, IO_ERROR }
