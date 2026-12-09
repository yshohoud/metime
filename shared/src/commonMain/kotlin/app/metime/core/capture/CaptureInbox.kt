package app.metime.core.capture

import app.metime.core.library.model.Validation
import app.metime.core.logging.coreLog
import app.metime.core.platform.PlatformServices
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.FileNotFoundException
import okio.IOException
import okio.Path
import okio.use

/**
 * Shares waiting to be applied to the library, one small file each in `inbox/` (research.md R1,
 * data-model.md Inbox entry). A share is durable once [write] returns: the file is written to a
 * temporary name, flushed to disk and renamed, so a crash leaves either the whole entry or none.
 */
@Suppress("TooManyFunctions") // The inbox's file operations, each small; splitting would scatter the format.
class CaptureInbox(
    private val platform: PlatformServices,
) {
    @Serializable
    data class Entry(
        val v: Int = 1,
        val id: String,
        val receivedAt: Long,
        val url: String? = null,
        val text: String? = null,
        val subject: String? = null,
        val reportedApp: String? = null,
        val previewTitle: String? = null,
        val previewImage: String? = null,
        /** How many times applying it failed unexpectedly (feature 003 review H1). */
        val failures: Int = 0,
        /** Feature 006 (research R8): playlists chosen on the share confirmation, added when applied. */
        val playlistIds: List<String> = emptyList(),
    ) {
        /** The share as received; the sharing app's preview title stands in for a missing subject. */
        fun payload(): SharePayload =
            SharePayload(url = url, text = text, subject = subject ?: previewTitle, reportedApp = reportedApp)
    }

    private val fs = platform.fileSystem
    private val dir = platform.locations.inboxDir
    private val quarantine = platform.locations.quarantineDir / "inbox"
    private val json = Json { ignoreUnknownKeys = true }

    /** Unreadable entries moved aside by [pending] so far (invariant 6: counted, never dropped). */
    var quarantinedCount: Int = 0
        private set

    /** Writes [payload] durably and returns its entry. Throws okio's IOException when it can't. */
    fun write(payload: SharePayload): Entry {
        val id = Validation.newId()
        fs.createDirectories(dir)
        // The picture is optional (FR-015a): one that can't be written doesn't stop the share (T108 review).
        val image =
            payload.preview?.image?.takeIf { it.isNotEmpty() }?.takeIf { bytes ->
                try {
                    writeDurably(dir / "$id.img", bytes)
                    true
                } catch (e: IOException) {
                    fs.delete(dir / "$id.img", mustExist = false)
                    coreLog.w {
                        "The sharing app's picture couldn't be stored (${e::class.simpleName}); saving without it"
                    }
                    false
                }
            }
        try {
            return writeEntry(id, payload, image != null)
        } catch (e: IOException) {
            // No half entry: the picture goes too, and the caller reports the failure.
            fs.delete(dir / "$id.img", mustExist = false)
            throw e
        }
    }

    private fun writeEntry(
        id: String,
        payload: SharePayload,
        hasImage: Boolean,
    ): Entry {
        val image = if (hasImage) "$id.img" else null
        val entry =
            Entry(
                id = id,
                receivedAt = platform.clock.now().toEpochMilliseconds(),
                url = payload.url?.take(TEXT_MAX),
                text = payload.text?.take(TEXT_MAX),
                subject = payload.subject?.take(TEXT_MAX),
                reportedApp = payload.reportedApp,
                previewTitle = payload.preview?.title,
                previewImage = image,
            )
        writeDurably(dir / "$id.json", json.encodeToString(Entry.serializer(), entry).encodeToByteArray())
        return entry
    }

    private companion object {
        /** The file holding how many set-aside shares the user has been told about. */
        private const val ACKNOWLEDGED = "acknowledged"

        /** Shared text is kept up to 10,000 characters; the entry keeps a little more for the parser. */
        const val TEXT_MAX = 20_000
    }

    /** Entries waiting, oldest first. Unreadable ones are moved to `quarantine/inbox/` and counted. */
    fun pending(): List<Entry> {
        if (!fs.exists(dir)) return emptyList()
        return fs
            .list(dir)
            .filter { it.name.endsWith(".json") }
            .mapNotNull(::read)
            .sortedWith(compareBy({ it.receivedAt }, { it.id }))
    }

    /** The sharing app's preview picture for [entry], if it gave one and it's still there. */
    fun previewImage(entry: Entry): ByteArray? {
        val name = entry.previewImage ?: return null
        val path = dir / name
        return if (fs.exists(path)) fs.read(path) { readByteArray() } else null
    }

    /** Deletes [id]'s files once the share is in the library. */
    fun remove(id: String) {
        fs.delete(dir / "$id.json", mustExist = false)
        fs.delete(dir / "$id.img", mustExist = false)
    }

    /** Test hook: puts an applied entry back, as if the app stopped before [remove]. */
    internal fun restore(entry: Entry) {
        fs.createDirectories(dir)
        writeDurably(dir / "${entry.id}.json", json.encodeToString(Entry.serializer(), entry).encodeToByteArray())
    }

    /** Moves an entry that can't be applied aside, keeping it (invariant 6). Left waiting if that fails. */
    fun quarantine(id: String) {
        try {
            fs.createDirectories(quarantine)
            listOf("$id.json", "$id.img").forEach { name ->
                if (fs.exists(dir / name)) fs.atomicMove(dir / name, quarantine / name)
            }
            quarantinedCount++
        } catch (e: IOException) {
            coreLog.w { "An inbox entry couldn't be set aside (${e::class.simpleName}); it stays waiting" }
        }
    }

    /** Records an unexpected failure applying [entry]; returns how many it has had (review H1). */
    fun recordFailure(entry: Entry): Int {
        val failed = entry.copy(failures = entry.failures + 1)
        try {
            writeDurably(dir / "${entry.id}.json", json.encodeToString(Entry.serializer(), failed).encodeToByteArray())
        } catch (e: IOException) {
            coreLog.w { "An inbox entry's failure count couldn't be saved (${e::class.simpleName})" }
        }
        return failed.failures
    }

    /** Shares set aside because they couldn't be applied, kept in `quarantine/inbox/` (invariant 6). */
    fun setAsideCount(): Int = if (fs.exists(quarantine)) fs.list(quarantine).count { it.name.endsWith(".json") } else 0

    /**
     * How many set-aside shares the user has been told about ([acknowledgeSetAside]), never more
     * than are kept: if some were removed, the newer ones are still reported.
     */
    fun acknowledgedSetAside(): Int {
        val file = quarantine / ACKNOWLEDGED
        val stored = if (fs.exists(file)) fs.read(file) { readUtf8() }.trim().toIntOrNull() ?: 0 else 0
        return stored.coerceIn(0, setAsideCount())
    }

    /**
     * Records that the user has been told about [seen] more set-aside shares: the number the notice
     * showed, so one set aside while it was on screen is still reported (batch 5 review).
     */
    fun acknowledgeSetAside(seen: Int) {
        val total = (acknowledgedSetAside() + seen).coerceAtMost(setAsideCount())
        fs.createDirectories(quarantine)
        val temp = quarantine / "$ACKNOWLEDGED.tmp"
        fs.write(temp) { writeUtf8(total.toString()) }
        fs.atomicMove(temp, quarantine / ACKNOWLEDGED)
    }

    /**
     * Feature 006 (research R8): records the playlists chosen for a waiting share, durably. False when
     * the entry isn't waiting any more (applied meanwhile, or never written).
     */
    fun choosePlaylists(
        id: String,
        playlistIds: List<String>,
    ): Boolean {
        val path = dir / "$id.json"
        if (!fs.exists(path)) return false
        val entry = read(path) ?: return false
        val chosen = entry.copy(playlistIds = (entry.playlistIds + playlistIds).distinct())
        writeDurably(path, json.encodeToString(Entry.serializer(), chosen).encodeToByteArray())
        return true
    }

    private fun read(path: Path): Entry? =
        try {
            json.decodeFromString(Entry.serializer(), fs.read(path) { readUtf8() }).takeIf { it.id.isNotEmpty() }
        } catch (e: SerializationException) {
            moveAside(path, e)
        } catch (e: IllegalArgumentException) {
            moveAside(path, e)
        } catch (_: FileNotFoundException) {
            // Applied and removed by another process (the Share Extension) meanwhile.
            null
        }

    private fun moveAside(
        path: Path,
        error: Exception,
    ): Entry? {
        coreLog.w { "An inbox entry couldn't be read (${error::class.simpleName}); kept in quarantine" }
        try {
            fs.createDirectories(quarantine)
            fs.atomicMove(path, quarantine / path.name)
            quarantinedCount++
        } catch (e: IOException) {
            coreLog.w { "It couldn't be moved aside (${e::class.simpleName}); it stays where it is" }
        }
        return null
    }

    private fun writeDurably(
        path: Path,
        bytes: ByteArray,
    ) {
        val temporary = path.parent!! / (path.name + ".tmp")
        fs.delete(temporary, mustExist = false)
        fs.openReadWrite(temporary, mustCreate = true).use { handle ->
            handle.write(0, bytes, 0, bytes.size)
            handle.flush()
        }
        fs.atomicMove(temporary, path)
    }
}
