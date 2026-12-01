package app.metime.core.capture

import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.SharingBasis

/**
 * What another app shared, as each platform's entry point reads it (contracts/share-entry.md).
 * Everything here is untrusted input (Constitution X): the core parses and validates it.
 */
data class SharePayload(
    /** The platform's separate URL field (iOS `public.url`), if any. */
    val url: String? = null,
    /** Shared text (Android `EXTRA_TEXT`, iOS `public.plain-text`). */
    val text: String? = null,
    /** Shared title or subject (Android `EXTRA_SUBJECT`/`EXTRA_TITLE`, iOS attributed title). */
    val subject: String? = null,
    /** Android package of the sending app, when the platform reports it (research.md R8). */
    val reportedApp: String? = null,
    /** A preview the sharing app handed over (research.md R6a). */
    val preview: SharedPreview? = null,
)

/** The sharing app's own preview of what it shared. */
class SharedPreview(
    val title: String?,
    /** Encoded image bytes read by the entry point; decoded and resized in the core. */
    val image: ByteArray?,
)

/** The link pulled out of a share, normalised (research.md R3). */
data class ParsedLink(
    val url: String,
    /** The title until details arrive: the shared title, a title-like line, else [readableTitle] (FR-009). */
    val title: String,
    /** A readable form of the address. */
    val readableTitle: String,
    /** The rest of the shared text, if any (FR-003). */
    val sharedText: String?,
)

/** What [ShareParser] found in a share. */
sealed interface ShareParse {
    data class Link(
        val link: ParsedLink,
    ) : ShareParse

    /** No link at all (FR-004). */
    data object NoLink : ShareParse

    /** A link MeTime can't save (FR-004, Constitution X). */
    data class Unsupported(
        val reason: LinkProblem,
    ) : ShareParse
}

/** What a link is, worked out on the device (research.md R4). */
data class Recognition(
    val source: String,
    val kind: ItemKind,
    val identityKey: String,
)

/**
 * The last item saved by sharing, as the debug menus show it (T084, quickstart scenario 7): what
 * was recognised, never its link or title (Constitution X).
 */
data class LastCapture(
    val source: String,
    val kind: String,
    val sharingApp: String?,
    val basis: String?,
    /** Which lookup step the kept picture came from, when one is kept. */
    val pictureStep: String?,
)

/** The app an item was shared from (research.md R8). */
data class SharingApp(
    val key: String?,
    val basis: SharingBasis,
)

/** Why a share had no link MeTime can save (FR-004). */
enum class LinkProblem {
    NOT_WEB,
    MALFORMED,
    TOO_LONG,
}

/** Why a save failed (FR-006, Constitution XI). */
enum class CaptureFailure {
    OUT_OF_SPACE,
    STORAGE_ERROR,
}

/** The result of a share, shown to the user (contracts/share-entry.md). */
sealed interface CaptureOutcome {
    data class Saved(
        val itemId: String,
    ) : CaptureOutcome

    data class AlreadySaved(
        val itemId: String,
    ) : CaptureOutcome

    /** Safe in the inbox and applied later; shown as "Saved" (research.md R1). */
    data object Queued : CaptureOutcome

    data object NoLink : CaptureOutcome

    data class UnsupportedLink(
        val reason: LinkProblem,
    ) : CaptureOutcome

    data class Failed(
        val reason: CaptureFailure,
    ) : CaptureOutcome
}
