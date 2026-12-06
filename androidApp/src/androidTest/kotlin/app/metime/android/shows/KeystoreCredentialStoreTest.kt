package app.metime.android.shows

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.KeystoreCredentialStore
import app.metime.core.shows.Credentials
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/** T079 (research R5): feed sign-ins sealed by a Keystore key, in a file outside backups. */
@RunWith(AndroidJUnit4::class)
class KeystoreCredentialStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.noBackupFilesDir, "test-credentials.bin")
    private val alias = "metime-test-credentials"
    private val store = KeystoreCredentialStore(file, alias)

    @After
    fun tearDown() {
        file.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }

    @Test
    fun putGetRemoveAndRemoveAll() {
        store.put("a", "feeds.example.com", Credentials("ana", "secret"))
        store.put("b", "other.example.com", Credentials("bo", "pw"))
        val a = store.get("a")!!
        assertEquals("feeds.example.com", a.host)
        assertEquals("ana", a.credentials.username)
        assertEquals("secret", a.credentials.password)
        store.remove("a")
        assertNull(store.get("a"))
        assertEquals("bo", store.get("b")?.credentials?.username)
        store.removeAll()
        assertNull(store.get("b"))
        assertFalse(file.exists())
    }

    @Test
    fun theFileIsOutsideBackupsAndHoldsNoPlainText() {
        store.put("a", "feeds.example.com", Credentials("ana", "secret-password"))
        assertTrue(file.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath))
        val raw = file.readBytes().decodeToString()
        assertFalse("secret-password" in raw)
        assertFalse("ana" in raw)
    }

    @Test
    fun theKeyCantBeExported() {
        store.put("a", "h", Credentials("u", "p"))
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)
        assertNull("Keystore keys never show their bytes", key.encoded)
    }

    @Test
    fun aDamagedFileIsUnreadableButANewSignInStartsItAgain() {
        store.put("a", "h", Credentials("u", "p"))
        file.writeBytes(ByteArray(64) { 7 })
        assertThrows(CredentialStoreUnavailable::class.java) { store.get("a") }
        // Nothing in it can be used, so a new sign-in starts the store again (US6 review).
        store.put("b", "h", Credentials("u2", "p2"))
        assertEquals("u2", store.get("b")?.credentials?.username)
        assertNull(store.get("a"))
    }

    @Test
    fun removingFromADamagedStoreEmptiesIt() {
        store.put("a", "h", Credentials("u", "p"))
        file.writeBytes(ByteArray(64) { 7 })
        store.remove("a")
        assertFalse(file.exists())
        assertNull(store.get("a"))
    }

    @Test
    fun aStoreWhoseKeyIsGoneIsDamagedNotStuck() {
        store.put("a", "h", Credentials("u", "p"))
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        assertThrows(CredentialStoreUnavailable::class.java) { store.get("a") }
        store.put("b", "h", Credentials("u2", "p2"))
        assertEquals("u2", store.get("b")?.credentials?.username)
    }
}
