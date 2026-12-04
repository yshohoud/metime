package app.metime.core.open

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.platform.DatabaseDriverFactory
import okio.Path

/** Real databases whose statements fail like a full disk while [failWhen] matches their SQL. */
internal class SwitchableFailures(
    private val real: DatabaseDriverFactory,
) : DatabaseDriverFactory by real {
    var failWhen: ((String) -> Boolean)? = null

    private fun check(sql: String) {
        if (failWhen?.invoke(sql) == true) error("[SQLITE_FULL] database or disk is full")
    }

    override fun open(
        db: Path,
        foreignKeys: Boolean,
    ): SqlDriver {
        val delegate = real.open(db, foreignKeys)
        return object : SqlDriver by delegate {
            override fun execute(
                identifier: Int?,
                sql: String,
                parameters: Int,
                binders: (SqlPreparedStatement.() -> Unit)?,
            ): QueryResult<Long> {
                check(sql)
                return delegate.execute(identifier, sql, parameters, binders)
            }

            override fun <R> executeQuery(
                identifier: Int?,
                sql: String,
                mapper: (SqlCursor) -> QueryResult<R>,
                parameters: Int,
                binders: (SqlPreparedStatement.() -> Unit)?,
            ): QueryResult<R> {
                check(sql)
                return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
            }
        }
    }
}
