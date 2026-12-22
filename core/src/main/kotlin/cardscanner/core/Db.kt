package cardscanner.core

/** The little that [InventoryStore] needs from SQLite, so that it runs on a phone and in tests alike. */
interface Db {
    /** Runs a statement and returns how many rows it changed. Arguments are Int, Long, String or null. */
    fun run(sql: String, vararg args: Any?): Int

    /** Runs an INSERT and returns the new row's id. */
    fun insert(sql: String, vararg args: Any?): Long

    fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T>

    /** All or nothing. May be nested. */
    fun <T> transaction(block: () -> T): T

    /** One result row; columns count from 0. */
    interface Row {
        fun int(column: Int): Int
        fun long(column: Int): Long
        fun text(column: Int): String
        fun isNull(column: Int): Boolean
    }
}
