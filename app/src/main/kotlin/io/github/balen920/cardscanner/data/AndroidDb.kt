package io.github.balen920.cardscanner.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteProgram
import android.database.sqlite.SQLiteStatement
import cardscanner.core.Db
import cardscanner.core.InventoryStore

/** Opens the inventory on this phone, creating it the first time and bringing it up to date after an update. */
fun openInventory(context: Context): InventoryStore {
    val helper = object : SQLiteOpenHelper(context, "inventory.db", null, InventoryStore.VERSION) {
        override fun onCreate(db: SQLiteDatabase) = InventoryStore(AndroidDb(db)).create()
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = InventoryStore(AndroidDb(db)).upgrade(oldVersion)
    }
    return InventoryStore(AndroidDb(helper.writableDatabase))
}

/** Lets [InventoryStore] use Android's SQLite. */
private class AndroidDb(private val database: SQLiteDatabase) : Db {

    override fun run(sql: String, vararg args: Any?): Int = statement(sql, args).use { it.executeUpdateDelete() }

    override fun insert(sql: String, vararg args: Any?): Long = statement(sql, args).use { it.executeInsert() }

    override fun <T> query(sql: String, vararg args: Any?, map: (Db.Row) -> T): List<T> {
        // The usual rawQuery can only pass text; this way numbers stay numbers.
        val cursor = database.rawQueryWithFactory(
            { _, driver, table, query ->
                query.bind(args)
                SQLiteCursor(driver, table, query)
            },
            sql, null, "",
        )
        return cursor.use {
            val row = Row(it)
            val found = ArrayList<T>(it.count)
            while (it.moveToNext()) found += map(row)
            found
        }
    }

    override fun <T> transaction(block: () -> T): T {
        database.beginTransaction()
        try {
            val result = block()
            database.setTransactionSuccessful()
            return result
        } finally {
            database.endTransaction()
        }
    }

    private fun statement(sql: String, args: Array<out Any?>): SQLiteStatement =
        database.compileStatement(sql).also { it.bind(args) }

    private fun SQLiteProgram.bind(args: Array<out Any?>) = args.forEachIndexed { i, value ->
        when (value) {
            null -> bindNull(i + 1)
            is Int -> bindLong(i + 1, value.toLong())
            is Long -> bindLong(i + 1, value)
            else -> bindString(i + 1, value.toString())
        }
    }

    private class Row(private val cursor: Cursor) : Db.Row {
        override fun int(column: Int): Int = cursor.getInt(column)
        override fun long(column: Int): Long = cursor.getLong(column)
        override fun text(column: Int): String = cursor.getString(column).orEmpty()
        override fun isNull(column: Int): Boolean = cursor.isNull(column)
    }
}
