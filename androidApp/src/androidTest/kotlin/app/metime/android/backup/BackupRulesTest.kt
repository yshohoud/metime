package app.metime.android.backup

import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/** T128, invariant 19: the library moves with the phone; caches and copies don't. */
@RunWith(AndroidJUnit4::class)
class BackupRulesTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** The library and shares not yet saved (feature 003, invariant 19). */
    private val library =
        setOf(
            "metime/library.db",
            "metime/library.db-wal",
            "metime/library.db-shm",
            "metime/inbox/",
        )

    /** Device-to-device transfer also takes the kept pictures; cloud backup can't (25 MB limit). */
    private val transfer = library + "metime/pictures/"

    /** Paths of every `<include>` element in a rules file, per section. */
    private fun includes(resource: Int): Map<String, Set<String>> {
        val parser: XmlResourceParser = context.resources.getXml(resource)
        val sections = mutableMapOf<String, MutableSet<String>>()
        var section = "full-backup-content"
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "cloud-backup", "device-transfer" -> section = parser.name
                "include" -> sections.getOrPut(section) { mutableSetOf() } += parser.getAttributeValue(null, "path")
            }
        }
        return sections
    }

    @Test
    fun backupIsAllowed() {
        assertTrue(context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }

    @Test
    fun cloudBackupAndDeviceTransferIncludeOnlyTheLibrary() {
        val rules = includes(R.xml.data_extraction_rules)
        assertEquals(library, rules["cloud-backup"])
        assertEquals(transfer, rules["device-transfer"])
    }

    @Test
    fun olderAndroidVersionsIncludeOnlyTheLibrary() {
        assertEquals(library, includes(R.xml.backup_rules)["full-backup-content"])
    }
}
