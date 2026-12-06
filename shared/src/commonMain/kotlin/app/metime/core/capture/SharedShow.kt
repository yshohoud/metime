package app.metime.core.capture

import app.metime.core.library.model.ItemKind
import app.metime.core.shows.FeedUrls
import app.metime.core.shows.ShowsRepository

/** A show shared to MeTime (feature 005 spec US5): keyed and addressed as if added in the app. */
internal object SharedShow {
    /** A feed's show is keyed by its https address, as when it's added in the app (FR-014). */
    fun keyed(recognition: Recognition): Recognition {
        if (recognition.kind != ItemKind.Show || isApple(recognition)) return recognition
        val address = FeedUrls.https(recognition.identityKey.removePrefix("show:")) ?: return recognition
        return recognition.copy(identityKey = ShowsRepository.identityKey(address))
    }

    /** Where a shared show is read from: a feed's https address, or the Apple link until it's looked up. */
    fun address(
        recognition: Recognition,
        url: String,
    ): String = if (isApple(recognition)) url else FeedUrls.https(url) ?: url

    private fun isApple(recognition: Recognition) = SourceRecognizer.appleShowId(recognition.identityKey) != null
}
