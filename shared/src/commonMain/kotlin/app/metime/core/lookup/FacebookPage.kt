package app.metime.core.lookup

/**
 * Reading a Facebook post's own page for [DetailsParser]. Facebook's embed plugin can't show group
 * posts ("This Facebook post is no longer available"), but the post's own page on www.facebook.com,
 * fetched without signing in, has Open Graph tags (seen 2026-12-09): `og:title` is the post's first
 * line followed by " | Facebook", `og:description` the start of its text and `og:image` its picture.
 * The general page parser reads them ([GeneralPage], with "Facebook" as the site's name); this turns
 * away Facebook's signed-out pages (its login page, its stock texts), which never describe an item:
 * nothing from them is kept, not even their picture (FR-017a).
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

    fun details(
        html: String,
        pageUrl: String,
        page: ItemDetails,
    ): ItemDetails {
        val metas = Html.metas(html)
        val texts =
            listOfNotNull(Html.meta(metas, "og:title"), Html.title(html), page.title)
                .map { Html.decodeEntities(it) }
        return if (!isPost(pageUrl) ||
            texts.any(::isSignedOut)
        ) {
            ItemDetails()
        } else {
            page.copy(siteName = FACEBOOK_SITE_NAME)
        }
    }

    /**
     * A title from the system's link preview (iOS) for a Facebook link: without " | Facebook", and
     * null when it's Facebook's own name or one of its signed-out pages.
     */
    fun previewTitle(title: String): String? =
        title
            .removeSuffix(" | $FACEBOOK_SITE_NAME")
            .trim()
            .takeUnless { it.isEmpty() || it.equals(FACEBOOK_SITE_NAME, ignoreCase = true) || isSignedOut(it) }

    private fun isSignedOut(text: String): Boolean {
        val lower = text.lowercase()
        return signedOutPhrases.any { it in lower }
    }

    /** False for Facebook's own login, checkpoint and home pages (a redirect away from the post). */
    private fun isPost(url: String): Boolean {
        val first =
            url
                .substringAfter("://")
                .substringAfter('/', "")
                .substringBefore('?')
                .substringBefore('/')
        return first.lowercase() !in ownPages
    }
}
