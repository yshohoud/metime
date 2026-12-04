package app.metime.android.open

import app.metime.core.open.sources.SourceProfiles
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * T017 (research R10, FR-012): every app a source profile names is declared in the manifest's
 * `<queries>`, so Android lets MeTime see whether it's installed; and Custom Tabs browsers are
 * visible (research R2). Adding a profile without declaring its packages fails here.
 */
class AppDeclarationsTest {
    private val manifest =
        DocumentBuilderFactory
            .newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))

    private fun queried(tag: String): List<String> {
        val queries = manifest.getElementsByTagName("queries").item(0) ?: return emptyList()
        val nodes = (queries as org.w3c.dom.Element).getElementsByTagName(tag)
        return (0 until nodes.length).map {
            (nodes.item(it) as org.w3c.dom.Element).getAttributeNS(ANDROID, "name")
        }
    }

    @Test
    fun everyProfileAppIsQueried() {
        val declared = queried("package").toSet()
        for (app in SourceProfiles.apps) {
            for (pkg in app.androidPackages) assertTrue("${app.name}: $pkg missing from <queries>", pkg in declared)
        }
    }

    @Test
    fun customTabsBrowsersAreVisible() {
        assertTrue(CUSTOM_TABS in queried("action"))
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val CUSTOM_TABS = "android.support.customtabs.action.CustomTabsService"
    }
}
