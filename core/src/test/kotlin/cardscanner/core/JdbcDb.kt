package cardscanner.core

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** A real SQLite database for tests. */
fun testDb(file: File): Db = JdbcDb(DriverManager.getConnection("jdbc:sqlite:${file.path}"))

private class JdbcDb(private val connection: Connection) : Db {
    override fun run(sql: String, vararg args: Any?): Int = prepare(sql, args).use { it.executeUpdate() }

    override fun insert(sql: String, vararg args: Any?): Long {
        run(sql, *args)
        return query("SELECT last_insert_rowid()") { it.long(0) }.single()
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Db.Row) -> T): List<T> =
        prepare(sql, args).use { statement ->
            val results = statement.executeQuery()
            val row = Row(results)
            buildList { while (results.next()) add(map(row)) }
        }

    override fun <T> transaction(block: () -> T): T {
        if (!connection.autoCommit) return block()
        connection.autoCommit = false
        try {
            return block().also { connection.commit() }
        } catch (e: Throwable) {
            connection.rollback()
            throw e
        } finally {
            connection.autoCommit = true
        }
    }

    private fun prepare(sql: String, args: Array<out Any?>): PreparedStatement =
        connection.prepareStatement(sql).apply { args.forEachIndexed { i, value -> setObject(i + 1, value) } }

    private class Row(private val results: ResultSet) : Db.Row {
        override fun int(column: Int) = results.getInt(column + 1)
        override fun long(column: Int) = results.getLong(column + 1)
        override fun text(column: Int): String = results.getString(column + 1).orEmpty()
        override fun isNull(column: Int): Boolean = results.getObject(column + 1) == null
    }
}
