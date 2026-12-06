package app.metime.core.platform

import app.metime.core.shows.Credentials
import app.metime.core.shows.StoredCredentials

/**
 * Shows' usernames and passwords, in the platform's secure store (research R5, Constitution III
 * and X): iOS Keychain, this device only; Android Keystore-encrypted, never backed up. Keyed by the
 * show's item id. Never in the library, an export, a log or a crash report.
 *
 * Throws only [CredentialStoreUnavailable]; the core treats that as "needs sign-in" and tells the
 * user, never as a reason to send a request without credentials.
 */
interface CredentialStore {
    @Throws(CredentialStoreUnavailable::class)
    fun put(
        showId: String,
        host: String,
        credentials: Credentials,
    )

    @Throws(CredentialStoreUnavailable::class)
    fun get(showId: String): StoredCredentials?

    @Throws(CredentialStoreUnavailable::class)
    fun remove(showId: String)

    /** Erase (FR-022 of feature 001). */
    @Throws(CredentialStoreUnavailable::class)
    fun removeAll()
}

/** The secure store is locked or unusable. */
class CredentialStoreUnavailable(
    message: String,
) : Exception(message)

/** A platform without a store yet (Android until User Story 6): every call says so. */
object UnavailableCredentialStore : CredentialStore {
    private fun unavailable(): Nothing = throw CredentialStoreUnavailable("No credential store on this platform yet")

    override fun put(
        showId: String,
        host: String,
        credentials: Credentials,
    ) = unavailable()

    override fun get(showId: String): StoredCredentials? = unavailable()

    // It holds nothing, so there's nothing to remove: erasing and deleting succeed.
    override fun remove(showId: String) = Unit

    override fun removeAll() = Unit
}
