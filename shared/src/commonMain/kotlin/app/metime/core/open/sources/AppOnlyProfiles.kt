package app.metime.core.open.sources

import app.metime.core.open.ExternalApp

/*
 * Sources that open in the in-app browser with "Open in <app>" (FR-012, research R3). Probe
 * schemes are used only to check the app is installed (iOS); packages are listed in `<queries>`
 * (Android). Each is declared on both platforms; the declarations tests fail otherwise (research R10).
 */

/** A plain web page: the in-app browser, no app (also used for unknown sources). */
object WebProfile : SourceProfile {
    override val key = "web"
    override val app: ExternalApp? = null
}

object InstagramProfile : SourceProfile {
    override val key = "instagram"
    override val app =
        ExternalApp("instagram", "Instagram", "instagram", listOf("com.instagram.android"), setOf("instagram.com"))
}

object TikTokProfile : SourceProfile {
    override val key = "tiktok"

    // TikTok ships a different package in some regions.
    override val app =
        ExternalApp(
            "tiktok",
            "TikTok",
            "snssdk1233",
            listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
            setOf("tiktok.com"),
        )
}

object XProfile : SourceProfile {
    override val key = "x"
    override val app = ExternalApp("x", "X", "twitter", listOf("com.twitter.android"), setOf("x.com", "twitter.com"))
}

object ThreadsProfile : SourceProfile {
    override val key = "threads"
    override val app =
        ExternalApp(
            "threads",
            "Threads",
            "barcelona",
            listOf("com.instagram.barcelona"),
            setOf("threads.net", "threads.com"),
        )
}
