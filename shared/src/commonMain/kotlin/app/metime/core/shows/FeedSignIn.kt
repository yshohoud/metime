package app.metime.core.shows

/**
 * The players' way to answer a private episode file's challenge with the core's rules (research
 * R5, R9, invariant 13): Basic or Digest, the strongest the server offers, only over https and only
 * to [credentialHost]'s host and port. Android's player calls it; iOS answers with URLCredential.
 */
object FeedSignIn {
    /** The `Authorization` header for [url]'s challenge [headers], or null when none may be sent. */
    fun authorization(
        headers: List<String>,
        credentials: Credentials,
        url: String,
        credentialHost: String,
    ): String? = AuthChallenge.answer(headers, credentials, url, credentialHost)

    /** [url]'s host and port as credentials are kept for it (`a.com`, `a.com:8443`). */
    fun origin(url: String): String? = FeedUrls.origin(url)
}
