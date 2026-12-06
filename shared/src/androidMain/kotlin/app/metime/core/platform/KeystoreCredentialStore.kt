package app.metime.core.platform

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.metime.core.shows.Credentials
import app.metime.core.shows.StoredCredentials
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Feed sign-ins on Android (feature 005 research R5, T080): one file in `noBackupFilesDir` (never
 * in backups or device transfer), encrypted with AES-GCM under a key that lives in the Android
 * Keystore and can't be exported. A file that can't be read (damaged, or its key gone after a
 * restore to another device) makes the store unavailable until Erase or a removal empties it; the
 * shows then ask to sign in again (FR-022). Nothing here is logged.
 */
class KeystoreCredentialStore(
    private val file: File,
    private val alias: String = KEY_ALIAS,
) : CredentialStore {
    @Serializable
    private data class Entry(
        val host: String,
        val username: String,
        val password: String,
    )

    private val lock = Any()

    override fun put(
        showId: String,
        host: String,
        credentials: Credentials,
    ) = synchronized(lock) {
        // A damaged store (its key gone, its file broken) holds nothing anyone can use: it starts
        // again rather than refusing every sign-in from now on (US6 review).
        val entries =
            when (val read = read()) {
                is Read.Ok -> read.entries
                Read.Damaged -> emptyMap()
                Read.Failed -> throw CredentialStoreUnavailable("The credential file couldn't be read")
            }
        writeAll(entries + (showId to Entry(host, credentials.username, credentials.password)))
    }

    override fun get(showId: String): StoredCredentials? =
        synchronized(lock) {
            readAll()[showId]?.let { StoredCredentials(it.host, Credentials(it.username, it.password)) }
        }

    override fun remove(showId: String) =
        synchronized(lock) {
            when (val read = read()) {
                is Read.Ok -> if (showId in read.entries) writeAll(read.entries - showId)
                // Nothing in it can be used: emptied, and the shows ask to sign in again.
                Read.Damaged -> deleteFile()
                // A passing failure: everyone else's sign-ins are kept, and the caller hears of it.
                Read.Failed -> throw CredentialStoreUnavailable("The credential file couldn't be read")
            }
        }

    override fun removeAll() = synchronized(lock) { deleteFile() }

    private fun deleteFile() {
        if (file.exists() && !file.delete()) throw CredentialStoreUnavailable("The credential file couldn't be deleted")
    }

    /** The entries; a damaged store reads as empty; one that can't be read now throws. */
    private fun readAll(): Map<String, Entry> =
        when (val read = read()) {
            is Read.Ok -> read.entries
            Read.Damaged, Read.Failed -> throw CredentialStoreUnavailable("The credential file couldn't be read")
        }

    private sealed interface Read {
        class Ok(
            val entries: Map<String, Entry>,
        ) : Read

        /** For good: the key is gone, or the file is short, altered or not ours. */
        data object Damaged : Read

        /** For now: the file or the Keystore couldn't be read this time. */
        data object Failed : Read
    }

    private fun read(): Read {
        if (!file.exists()) return Read.Ok(emptyMap())
        return try {
            val bytes = file.readBytes()
            val key = existingKey()
            if (bytes.size <= IV_BYTES || key == null) return Read.Damaged
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            val plain = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
            Read.Ok(json.decodeFromString<Map<String, Entry>>(plain.decodeToString()))
        } catch (_: AEADBadTagException) {
            Read.Damaged // Altered, or sealed under a key that has since changed.
        } catch (_: SerializationException) {
            Read.Damaged
        } catch (_: IllegalArgumentException) {
            Read.Damaged // A JSON shape that isn't ours.
        } catch (_: GeneralSecurityException) {
            Read.Failed
        } catch (_: IOException) {
            Read.Failed
        } catch (_: ProviderException) {
            Read.Failed // The Keystore's own failure, seen on some devices.
        }
    }

    private fun writeAll(entries: Map<String, Entry>) {
        if (entries.isEmpty()) return deleteFile()
        val sealed = seal(entries)
        // Written beside, then moved over: a crash never leaves half a file.
        val temp = File(file.parentFile, file.name + ".tmp")
        // Why it couldn't be written, by kind only (Constitution X), or null once it's in place.
        val failure: String? =
            try {
                file.parentFile?.mkdirs()
                temp.writeBytes(sealed)
                if (temp.renameTo(file)) null else "rename"
            } catch (e: IOException) {
                temp.delete()
                e::class.simpleName ?: "IOException"
            }
        if (failure != null) throw CredentialStoreUnavailable("The credential file couldn't be written ($failure)")
    }

    /** The entries encrypted under the Keystore key: the 12-byte IV, then the ciphertext and tag. */
    private fun seal(entries: Map<String, Entry>): ByteArray =
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.iv + cipher.doFinal(json.encodeToString(entries).encodeToByteArray())
        } catch (e: GeneralSecurityException) {
            throw CredentialStoreUnavailable("The credentials couldn't be sealed (${e::class.simpleName})")
        } catch (e: IOException) {
            throw CredentialStoreUnavailable("The credentials couldn't be sealed (${e::class.simpleName})")
        } catch (e: ProviderException) {
            throw CredentialStoreUnavailable("The credentials couldn't be sealed (${e::class.simpleName})")
        }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun key(): SecretKey =
        existingKey() ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            .apply {
                init(
                    KeyGenParameterSpec
                        .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(KEY_BITS)
                        .build(),
                )
            }.generateKey()

    companion object {
        const val KEY_ALIAS = "metime-feed-credentials"
        const val FILE_NAME = "feed-credentials.bin"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val KEY_BITS = 256
        private val json = Json { ignoreUnknownKeys = true }
    }
}
