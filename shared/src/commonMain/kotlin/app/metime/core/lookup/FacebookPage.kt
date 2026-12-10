package app.metime.core.lookup

import app.metime.core.library.model.Visibility

/**
 * Reading a Facebook post's own page for [DetailsParser]. Facebook's embed plugin can't show group
 * posts ("This Facebook post is no longer available"), but the post's own page on www.facebook.com,
 * fetched without signing in, has Open Graph tags (seen 2026-12-09): `og:title` is the post's first
 * line followed by " | Facebook", `og:description` the start of its text and `og:image` its picture.
 * The general page parser reads them ([GeneralPage], with "Facebook" as the site's name); this turns
 * away Facebook's signed-out pages (its login page, its stock texts), which never describe an item:
 * nothing from them is kept, not even their picture (FR-017a). Both say what a signed-out visitor
 * gets: the embed player whether it shows the item ([ItemDetails.embeddable]), the page whether
 * it's public or asks to log in ([ItemDetails.visibility]).
 */
internal object FacebookPage {
    const val FACEBOOK_SITE_NAME = "Facebook"

    /** Phrases in the titles and texts of Facebook's signed-out pages (seen 2026-12-09). */
    private val signedOutPhrases =
        listOf(
            "log in or sign up",
            "log into facebook",
            "log in to facebook",
            "see posts, photos and more on facebook",
            "facebook helps you connect and share",
            "create an account or log in",
        )

    /** First path parts of Facebook's own pages that a post can redirect to. */
    private val ownPages = setOf("", "login", "login.php", "checkpoint", "recover")

    /**
     * Classes of the notice Facebook's player shows instead of an item, signed out (seen 2026-12-10):
     * a video it won't embed ("content owned by someone else") and a post it can't show ("no longer
     * available", also for posts that aren't public).
     */
    private val videoElement = Regex("""<video\s[^>]*>""", RegexOption.IGNORE_CASE)

    private val playerNotices = listOf("class=\"_3i0p\"", "class=\"_1q3v\"")

    /** Facebook's embed player page ([found] is what it shows): whether it shows the item at all. */
    fun embed(
        html: String,
        found: ItemDetails?,
    ): ItemDetails? {
        // A real video element (it has attributes; a template in a script doesn't), or the post itself.
        // A working player page also carries a hidden "Video unavailable" notice, so the notice
        // counts only without them (seen 2026-12-10).
        val shows = found?.describesItem() == true || videoElement.containsMatchIn(html)
        return when {
            // Shown to a signed-out visitor, so anyone can see it.
            shows -> (found ?: ItemDetails()).copy(embeddable = true, visibility = Visibility.Public)
            playerNotices.any { it in html } -> ItemDetails(embeddable = false)
            else -> found
        }
    }

    fun details(
        html: String,
        pageUrl: String,
        page: ItemDetails,
    ): ItemDetails {
        val metas = Html.metas(html)
        val texts =
            listOfNotNull(Html.meta(metas, "og:title"), Html.title(html), page.title)
                .map { Html.decodeEntities(it) }
        return when {
            // Sent to log in, or shown only Facebook's sign-up texts: only signed-in people can see it.
            isLogin(pageUrl) || texts.any(::isSignedOut) -> ItemDetails(visibility = Visibility.Private)
            // Sent to the home page: perhaps gone, perhaps hidden; not known.
            !isPost(pageUrl) -> ItemDetails()
            page.describesItem() ->
                page.copy(
                    title = page.title?.let(::withoutLead),
                    siteName = FACEBOOK_SITE_NAME,
                    visibility = Visibility.Public,
                )
            else -> page.copy(siteName = FACEBOOK_SITE_NAME)
        }
    }

    /**
     * A title from the system's link preview (iOS) for a Facebook link: without " | Facebook", and
     * null when it's Facebook's own name or one of its signed-out pages.
     */
    fun previewTitle(title: String): String? =
        withoutLead(title.removeSuffix(" | $FACEBOOK_SITE_NAME").trim())
            .takeUnless { it.isEmpty() || it.equals(FACEBOOK_SITE_NAME, ignoreCase = true) || isSignedOut(it) }

    /**
     * Facebook puts what it knows before a post's own words: counts on a reel or video ("48K views ·
     * 91K reactions | I'm 59…"), the group's name on a group post ("Claude Ai Community | …"), seen
     * 2026-12-10. Everything up to and including the first " | " goes, unless what follows is
     * nothing or only Facebook's own name (a page title such as "Jane's birthday | Facebook").
     */
    fun withoutLead(title: String): String {
        val rest = title.substringAfter(" | ", missingDelimiterValue = "").trim()
        return if (rest.isEmpty() || rest.equals(FACEBOOK_SITE_NAME, ignoreCase = true)) title else rest
    }

    private fun isSignedOut(text: String): Boolean {
        val lower = text.lowercase()
        return signedOutPhrases.any { it in lower }
    }

    /** False for Facebook's own login, checkpoint and home pages (a redirect away from the post). */
    private fun isPost(url: String): Boolean = firstPathPart(url) !in ownPages

    /** Facebook's login and checkpoint pages: where a post sends a visitor who must sign in. */
    private fun isLogin(url: String): Boolean = firstPathPart(url) in loginPages

    private fun firstPathPart(url: String): String =
        url
            .substringAfter("://")
            .substringAfter('/', "")
            .substringBefore('?')
            .substringBefore('/')
            .lowercase()

    private val loginPages = setOf("login", "login.php", "checkpoint")
}
