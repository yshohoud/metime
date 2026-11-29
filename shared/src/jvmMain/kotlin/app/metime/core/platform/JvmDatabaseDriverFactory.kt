package app.metime.core.platform

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import okio.Path
import java.util.Properties

/** JVM driver, used by the core's fast tests. */
class JvmDatabaseDriverFactory : DatabaseDriverFactory {
    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver {
        val properties =
            Properties().apply {
                setProperty("foreign_keys", foreignKeys.toString())
                setProperty("journal_mode", "WAL")
            }
        return JdbcSqliteDriver("jdbc:sqlite:$db", properties)
    }
}
