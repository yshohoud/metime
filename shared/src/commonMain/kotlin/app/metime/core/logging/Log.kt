package app.metime.core.logging

import co.touchlab.kermit.Logger

/**
 * On-device logging only: Kermit's default platform writers (Logcat, OSLog), with no network
 * sink (T033).
 *
 * Rule (Constitution X): log messages MUST NOT include item titles, URLs, file names or paths,
 * note text, email addresses or account IDs. Log counts, versions, states and error types instead.
 */
internal val coreLog: Logger = Logger.withTag("MeTimeCore")
