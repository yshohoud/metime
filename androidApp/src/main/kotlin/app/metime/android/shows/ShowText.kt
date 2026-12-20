package app.metime.android.shows

import android.content.res.Resources
import android.text.format.DateUtils
import app.metime.android.R
import app.metime.android.library.CardText
import app.metime.core.feed.ItemLength
import app.metime.core.shows.AddFailure
import app.metime.core.shows.CheckOutcome
import app.metime.core.shows.CheckStatus
import app.metime.core.shows.Show
import app.metime.core.shows.ShowSummary
import app.metime.core.shows.ShowType

/** The words for shows, the same as the iOS app's (feature 005). */
object ShowText {
    /** "Podcast" or "Blog" for a show's card (research R12). */
    fun kind(
        res: Resources,
        show: ShowSummary,
    ): String =
        res.getString(
            when (show.type) {
                ShowType.PODCAST -> R.string.show_kind_podcast
                ShowType.BLOG -> R.string.show_kind_blog
                ShowType.PENDING -> R.string.show_kind_show
            },
        )

    /** "12 episodes" or "12 posts". */
    fun count(
        res: Resources,
        show: ShowSummary,
    ): String =
        res.getQuantityString(
            if (show.type == ShowType.BLOG) R.plurals.show_posts else R.plurals.show_episodes,
            show.episodeCount,
            show.episodeCount,
        )

    /** "Podcast, <title>, 12 episodes, 3 new" (FR-004), then a sign-in or update problem. */
    fun label(
        res: Resources,
        title: String,
        show: ShowSummary,
        length: ItemLength? = null,
    ): String =
        listOfNotNull(
            kind(res, show),
            title,
            count(res, show),
            length?.let { CardText.spokenLength(res, it) },
            res.getString(R.string.show_new, show.newCount).takeIf { show.newCount > 0 },
            signInText(res, show.needsSignIn, show.hasCredentials),
            res.getString(R.string.show_couldnt_update).takeIf { show.lastCheckFailed },
        ).joinToString(", ")

    fun signInText(
        res: Resources,
        needsSignIn: Boolean,
        hasCredentials: Boolean,
    ): String? =
        when {
            !needsSignIn -> null
            hasCredentials -> res.getString(R.string.show_sign_in_failed)
            else -> res.getString(R.string.show_needs_sign_in)
        }

    fun addFailure(
        res: Resources,
        reason: AddFailure,
    ): String =
        res.getString(
            when (reason) {
                AddFailure.NOT_A_FEED -> R.string.add_failure_not_a_feed
                AddFailure.INSECURE -> R.string.add_failure_insecure
                AddFailure.OFFLINE -> R.string.add_failure_offline
                AddFailure.SERVER_ERROR -> R.string.add_failure_server
                AddFailure.TOO_LARGE -> R.string.add_failure_too_large
                AddFailure.SIGN_IN_FAILED -> R.string.add_failure_sign_in
                AddFailure.NOT_WEB_ADDRESS -> R.string.add_failure_not_web
                AddFailure.GONE -> R.string.add_failure_gone
                AddFailure.STORAGE -> R.string.add_failure_storage
            },
        )

    /** Why the last check failed, in a few words (FR-062); null when it didn't. */
    fun reason(
        res: Resources,
        outcome: CheckOutcome,
    ): String? =
        when (outcome) {
            CheckOutcome.OK, CheckOutcome.NOT_MODIFIED -> null
            CheckOutcome.SIGN_IN_FAILED -> res.getString(R.string.show_reason_sign_in)
            CheckOutcome.NOT_A_FEED -> res.getString(R.string.show_reason_not_a_feed)
            CheckOutcome.GONE -> res.getString(R.string.show_reason_gone)
            CheckOutcome.SERVER_ERROR -> res.getString(R.string.show_reason_server)
            CheckOutcome.NETWORK -> res.getString(R.string.show_reason_network)
            CheckOutcome.TOO_LARGE -> res.getString(R.string.show_reason_too_large)
            CheckOutcome.INSECURE -> res.getString(R.string.show_reason_insecure)
        }

    /**
     * The show's status line (FR-031, FR-062): "Updating…", "Needs sign-in", or whether the last check
     * failed and when it last worked. This session's check first: an offline one isn't recorded, but
     * it still failed (scenario 4.5).
     */
    fun status(
        res: Resources,
        show: Show,
        status: CheckStatus,
        now: Long,
    ): String {
        if (status is CheckStatus.Checking) return res.getString(R.string.show_updating)
        // Stored credentials turned down say so, as the card does (FR-022).
        if (show.needsSignIn) {
            return res.getString(if (show.hasCredentials) R.string.show_sign_in_failed else R.string.show_needs_sign_in)
        }
        val outcome = (status as? CheckStatus.Done)?.outcome ?: show.lastOutcome
        val failure = outcome?.let { reason(res, it) }?.let { res.getString(R.string.show_couldnt_update_because, it) }
        val updated =
            show.lastSuccessAt?.let {
                val ago = DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS).toString()
                res.getString(R.string.show_updated, ago)
            }
        return listOfNotNull(failure, updated).joinToString(" · ")
    }

    /** "1 h 5 min" or "45 min". */
    fun minutes(
        res: Resources,
        seconds: Long,
    ): String {
        val minutes = (seconds + SECONDS - 1) / SECONDS
        return if (minutes >= SECONDS) {
            res.getString(R.string.duration_hours_minutes, (minutes / SECONDS).toInt(), (minutes % SECONDS).toInt())
        } else {
            res.getString(R.string.duration_minutes, minutes.toInt())
        }
    }

    /** "12:34" or "1:02:03". */
    fun clock(seconds: Double): String {
        val total = seconds.coerceAtLeast(0.0).toLong()
        val h = total / HOUR
        val m = (total % HOUR) / SECONDS
        val s = total % SECONDS
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private const val SECONDS = 60L
    private const val HOUR = 3_600L
}
