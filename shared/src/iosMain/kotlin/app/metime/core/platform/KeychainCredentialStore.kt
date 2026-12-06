package app.metime.core.platform

import app.metime.core.shows.Credentials
import app.metime.core.shows.StoredCredentials

/**
 * The Keychain, as the app implements it in Swift (research R5). It answers with statuses rather
 * than throwing: an error thrown from Swift would reach the core as a generic exception, never as
 * [CredentialStoreUnavailable].
 */
interface KeychainAccess {
    fun put(
        showId: String,
        host: String,
        username: String,
        password: String,
    ): KeychainStatus

    fun get(showId: String): KeychainEntry

    fun remove(showId: String): KeychainStatus

    fun removeAll(): KeychainStatus
}

enum class KeychainStatus { OK, NOT_FOUND, UNAVAILABLE }

/** What [KeychainAccess.get] found; the fields are set only with [KeychainStatus.OK]. */
class KeychainEntry(
    val status: KeychainStatus,
    val host: String? = null,
    val username: String? = null,
    val password: String? = null,
) {
    override fun toString(): String = "KeychainEntry($status)"
}

/** [CredentialStore] over the app's Keychain code. */
class KeychainCredentialStore(
    private val keychain: KeychainAccess,
) : CredentialStore {
    override fun put(
        showId: String,
        host: String,
        credentials: Credentials,
    ) = requireUsable(keychain.put(showId, host, credentials.username, credentials.password))

    override fun get(showId: String): StoredCredentials? {
        val entry = keychain.get(showId)
        return when (entry.status) {
            KeychainStatus.NOT_FOUND -> null
            KeychainStatus.UNAVAILABLE -> throw CredentialStoreUnavailable("The Keychain couldn't be read")
            KeychainStatus.OK -> {
                val host = entry.host
                val username = entry.username
                val password = entry.password
                if (host == null || username == null || password == null) {
                    null
                } else {
                    StoredCredentials(host, Credentials(username, password))
                }
            }
        }
    }

    override fun remove(showId: String) = requireUsable(keychain.remove(showId))

    override fun removeAll() = requireUsable(keychain.removeAll())

    /** Nothing to remove is success; only an unusable Keychain is an error. */
    private fun requireUsable(status: KeychainStatus) {
        if (status == KeychainStatus.UNAVAILABLE) throw CredentialStoreUnavailable("The Keychain couldn't be used")
    }
}
