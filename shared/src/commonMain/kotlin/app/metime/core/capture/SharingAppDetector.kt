package app.metime.core.capture

import app.metime.core.library.model.SharingBasis
import app.metime.core.library.model.Validation

/**
 * Which app an item was shared from (FR-027a, research.md R8): what the platform reports (Android),
 * else the share's text, else the link's source; otherwise unknown. Pure, on the device, no I/O
 * (FR-027b). The result is library data like any other, never logged (FR-027c).
 */
object SharingAppDetector {
    private const val ANDROID_REFERRER = "android-app://"
    private const val PACKAGE_PREFIX = "android:"

    /** Android packages of the apps in spec User Story 4 and common browsers and messengers. */
    private val packages =
        mapOf(
            "com.google.android.youtube" to "youtube",
            "com.google.android.apps.youtube.music" to "youtube-music",
            "com.zhiliaoapp.musically" to "tiktok",
            "com.ss.android.ugc.trill" to "tiktok",
            "com.instagram.android" to "instagram",
            "com.facebook.katana" to "facebook",
            "com.facebook.lite" to "facebook",
            "com.twitter.android" to "x",
            "com.instagram.barcelona" to "threads",
            "com.spotify.music" to "spotify",
            "com.android.chrome" to "chrome",
            "com.chrome.beta" to "chrome",
            "org.mozilla.firefox" to "firefox",
            "com.microsoft.emmx" to "edge",
            "com.sec.android.app.sbrowser" to "samsung-internet",
            "com.brave.browser" to "brave",
            "com.opera.browser" to "opera",
            "com.whatsapp" to "whatsapp",
            "org.telegram.messenger" to "telegram",
            "com.reddit.frontpage" to "reddit",
            "com.google.android.gm" to "gmail",
        )

    /** Packages that are never the sharing app: MeTime itself and the system's share sheet. */
    private val ignoredPackages = setOf("android", "com.android.intentresolver", "com.android.systemui")
    private val ownPackagePrefixes = listOf("com.shohoud.metime", "app.metime")

    /** Sentences apps add to what they share (case-insensitive), by app key. */
    private val textTraits =
        listOf(
            "on tiktok" to "tiktok",
            "on spotify" to "spotify",
            "on instagram" to "instagram",
            "on threads" to "threads",
        )

    /** Sources whose links nearly always come from their own app. */
    private val appSources = setOf("youtube", "tiktok", "instagram", "facebook", "x", "threads", "spotify")

    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

    /** [source] is what the shared link was recognised as (research.md R4). */
    fun detect(
        reported: String?,
        text: String?,
        source: String,
    ): SharingApp {
        reportedKey(reported)?.let { return it }
        val fromText =
            text?.lowercase()?.let { lower ->
                textTraits.firstOrNull { (trait, _) -> trait in lower }?.second
            }
        val fromLink = source.takeIf { it in appSources }
        val inferred = fromText ?: fromLink
        return if (inferred !=
            null
        ) {
            SharingApp(inferred, SharingBasis.Inferred)
        } else {
            SharingApp(null, SharingBasis.Unidentified)
        }
    }

    /** The reported app, or null when nothing usable was reported. */
    private fun reportedKey(reported: String?): SharingApp? {
        val pkg = reported?.trim()?.removePrefix(ANDROID_REFERRER)?.trimEnd('/') ?: return null
        val usable =
            packageName.matches(pkg) &&
                pkg.length + PACKAGE_PREFIX.length <= Validation.SHARED_FROM_APP_MAX &&
                pkg !in ignoredPackages &&
                ownPackagePrefixes.none { pkg == it || pkg.startsWith("$it.") }
        return if (usable) SharingApp(packages[pkg] ?: "$PACKAGE_PREFIX$pkg", SharingBasis.Reported) else null
    }
}
