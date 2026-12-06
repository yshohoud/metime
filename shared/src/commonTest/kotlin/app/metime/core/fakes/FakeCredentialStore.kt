package app.metime.core.fakes

import app.metime.core.platform.CredentialStore
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.shows.Credentials
import app.metime.core.shows.StoredCredentials

/** An in-memory credential store; [locked] makes every call fail as a locked Keychain would. */
class FakeCredentialStore : CredentialStore {
    val entries = mutableMapOf<String, StoredCredentials>()
    var locked = false

    private fun check() {
        if (locked) throw CredentialStoreUnavailable("locked")
    }

    override fun put(
        showId: String,
        host: String,
        credentials: Credentials,
    ) {
        check()
        entries[showId] = StoredCredentials(host, credentials)
    }

    override fun get(showId: String): StoredCredentials? {
        check()
        return entries[showId]
    }

    override fun remove(showId: String) {
        check()
        entries.remove(showId)
    }

    override fun removeAll() {
        check()
        entries.clear()
    }
}
