package app.metime.android.diagnostics

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.core.platform.DiagnosticsConfig
import io.sentry.Hint
import io.sentry.SentryEvent
import io.sentry.SpanId
import io.sentry.android.core.SentryAndroidOptions
import io.sentry.protocol.Device
import io.sentry.protocol.MeasurementValue
import io.sentry.protocol.SentryId
import io.sentry.protocol.SentrySpan
import io.sentry.protocol.SentryTransaction
import io.sentry.protocol.TransactionInfo
import io.sentry.protocol.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** T140, T143: what the Sentry bridge lets through, and what it deletes when turned off. */
@RunWith(AndroidJUnit4::class)
class SentryBridgeTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val bridge = SentryBridge(context, dsn = "")

    private fun options(
        crash: Boolean,
        usage: Boolean,
    ) = SentryAndroidOptions().also { bridge.configure(it, DiagnosticsConfig(crash, usage, INSTALL_ID)) }

    private fun transaction(): SentryTransaction {
        val span =
            { op: String, description: String ->
                SentrySpan(
                    1.0,
                    2.0,
                    SentryId(),
                    SpanId(),
                    null,
                    op,
                    description,
                    null,
                    null,
                    emptyMap<String, String>(),
                    emptyMap<String, MeasurementValue>(),
                    mutableMapOf<String, Any>("file.path" to "/data/x"),
                )
            }
        return SentryTransaction(
            "MainActivity",
            1.0,
            2.0,
            mutableListOf(
                span("ui.load", "MainActivity"),
                span("file.read", "/data/user/0/x/files/Family Holiday.mp4"),
            ),
            emptyMap<String, MeasurementValue>(),
            TransactionInfo("component"),
        ).apply {
            user = User().apply { id = "sentry-installation-id" }
            setTag("url", "https://example.com/watch?v=1")
            contexts.setDevice(Device().apply { id = "device-id" })
        }
    }

    @Test
    fun transactionsAreDroppedUnlessUsageDiagnosticsAreOn() {
        assertNull(options(crash = true, usage = false).beforeSendTransaction!!.execute(transaction(), Hint()))
    }

    @Test
    fun transactionsCarryNoIdentityPathsOrUrls() {
        val sent = options(crash = false, usage = true).beforeSendTransaction!!.execute(transaction(), Hint())!!
        assertNull(sent.user)
        assertNull(sent.contexts.device?.id)
        assertEquals("[removed]", sent.tags!!["url"])
        assertEquals(listOf("ui.load"), sent.spans.map { it.op })
        assertEquals(INSTALL_ID, sent.tags!!["install_id"])
    }

    @Test
    fun eventsCarryNoSentryIdentity() {
        val event =
            SentryEvent().apply {
                user = User().apply { id = "sentry-installation-id" }
                contexts.setDevice(Device().apply { id = "device-id" })
            }
        val sent = options(crash = false, usage = true).beforeSend!!.execute(event, Hint())!!
        assertNull(sent.user)
        assertNull(sent.contexts.device?.id)
    }

    @Test
    fun stoppingDeletesSentrysOwnInstallId() {
        val installation = File(context.filesDir, "INSTALLATION").apply { writeText("abc") }
        bridge.stop()
        assertFalse(installation.exists())
    }

    private companion object {
        const val INSTALL_ID = "00000000-0000-4000-8000-000000000000"
    }
}
