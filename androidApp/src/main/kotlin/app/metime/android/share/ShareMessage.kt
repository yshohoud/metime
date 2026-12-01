package app.metime.android.share

import androidx.annotation.StringRes
import app.metime.android.R
import app.metime.core.capture.CaptureFailure
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.LinkProblem

/** What the user is told after a share (contracts/share-entry.md, FR-006). */
sealed interface ShareMessage {
    val text: Int

    /** Saved or already saved: a brief Toast. */
    data class Brief(
        @StringRes override val text: Int,
    ) : ShareMessage

    /** Not saved: a card that stays long enough to read. */
    data class Problem(
        @StringRes override val text: Int,
    ) : ShareMessage

    companion object {
        fun of(outcome: CaptureOutcome): ShareMessage =
            when (outcome) {
                is CaptureOutcome.Saved, CaptureOutcome.Queued -> Brief(R.string.share_saved)
                is CaptureOutcome.AlreadySaved -> Brief(R.string.share_already_saved)
                CaptureOutcome.NoLink -> Problem(R.string.share_no_link)
                is CaptureOutcome.UnsupportedLink ->
                    when (outcome.reason) {
                        LinkProblem.NOT_WEB, LinkProblem.MALFORMED, LinkProblem.TOO_LONG ->
                            Problem(
                                R.string.share_unsupported_link,
                            )
                    }
                is CaptureOutcome.Failed ->
                    when (outcome.reason) {
                        CaptureFailure.OUT_OF_SPACE -> Problem(R.string.share_out_of_space)
                        CaptureFailure.STORAGE_ERROR -> Problem(R.string.share_storage_error)
                    }
            }
    }
}
