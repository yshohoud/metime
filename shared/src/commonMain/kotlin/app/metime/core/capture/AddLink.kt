package app.metime.core.capture

import app.metime.core.library.model.ItemKind
import app.metime.core.shows.AddFailure
import app.metime.core.shows.AddResult
import app.metime.core.shows.Credentials
import app.metime.core.shows.ShowAddress
import app.metime.core.shows.Shows

/**
 * "Add item": any link pasted in the app (feature 005 FR-010, FR-012, research R6). A podcast or
 * blog is followed; anything else is saved exactly as sharing it saves it ([CaptureService]).
 */
class AddLink internal constructor(
    private val shows: Shows,
    private val capture: CaptureService,
    private val supportsShows: Boolean,
) {
    /**
     * Adds the link in [text]: an address, with or without `https://`, or text with a link in it. A
     * post, video or episode from a known app is saved at once, with nothing sent first. Any other
     * address is read to see whether it's a show; when it isn't, or can't be read, it's saved as a
     * link. With [credentials] the address is a feed, so the feed's own answer is given.
     */
    @Throws(Exception::class)
    suspend fun add(
        text: String,
        credentials: Credentials? = null,
    ): AddResult {
        val payload = payloadOf(text)
        val link = payload?.let(::linkIn)
        return when {
            link != null && LinkScope.isSingleItem(link) -> save(payload)
            // Not a link to save: a feed with its sign-in in the address, or a mistake to explain.
            link == null || credentials != null -> shows.add(text, credentials)
            else -> {
                val result = shows.addShowPage(addressIn(text, link))
                if (result is AddResult.Failed && savesInstead(result.reason, link)) save(payload) else result
            }
        }
    }

    /** Saves the link in [text] as it is, when the user would rather not pick a feed or sign in. */
    @Throws(Exception::class)
    suspend fun saveLink(text: String): AddResult =
        // An address with a user and password in it is saved without them.
        (payloadOf(text) ?: (ShowAddress.parse(text) as? ShowAddress.Parsed.Ok)?.let { SharePayload(url = it.url) })
            ?.let { save(it) } ?: AddResult.Failed(AddFailure.NOT_WEB_ADDRESS)

    /** [text] as a share, or null when it holds no link, or one with a user and password in it. */
    private fun payloadOf(text: String): SharePayload? {
        val shared = SharePayload(text = text)
        if (linkIn(shared) != null) return shared
        val bare = ShowAddress.parse(text) as? ShowAddress.Parsed.Ok
        return bare?.takeIf { it.credentials == null }?.let { SharePayload(url = it.url) }
    }

    private fun linkIn(payload: SharePayload): String? = (ShareParser.parse(payload) as? ShareParse.Link)?.link?.url

    /**
     * The address to read: [link], without the click identifiers apps add to what they copy (invariant
     * 23). A feed's address is read exactly as given, since a private one may need every parameter.
     */
    private fun addressIn(
        text: String,
        link: String,
    ): String {
        val given = text.trim()
        val isFeedAsGiven = isShow(link) && given.none(Char::isWhitespace) && Wrappers.unwrap(given) == given
        return if (isFeedAsGiven) given else link
    }

    private fun isShow(link: String) = SourceRecognizer.recognize(link, supportsShows).kind == ItemKind.Show

    /**
     * Whether a link that gave no show is saved. A full disk would fail again. A feed address is saved
     * as a show, so only when it may work later (offline, or the site had a problem): one that has no
     * feed would never update.
     */
    private fun savesInstead(
        reason: AddFailure,
        link: String,
    ): Boolean =
        when {
            reason == AddFailure.STORAGE -> false
            isShow(link) -> reason == AddFailure.OFFLINE || reason == AddFailure.SERVER_ERROR
            else -> true
        }

    private suspend fun save(payload: SharePayload): AddResult =
        when (capture.capture(payload)) {
            // Queued is safe in the inbox and applied shortly, as for a share.
            is CaptureOutcome.Saved, CaptureOutcome.Queued -> AddResult.LinkSaved(alreadySaved = false)
            is CaptureOutcome.AlreadySaved -> AddResult.LinkSaved(alreadySaved = true)
            CaptureOutcome.NoLink, is CaptureOutcome.UnsupportedLink -> AddResult.Failed(AddFailure.NOT_WEB_ADDRESS)
            is CaptureOutcome.Failed -> AddResult.Failed(AddFailure.STORAGE)
        }
}
