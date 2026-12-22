package com.sara.assistant

import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File

/** Android ka built-in SQLite. */
class AndroidSqlDb(file: File) : SqlDb {
    private val db: SQLiteDatabase = SQLiteDatabase.openDatabase(file.path, null,
        SQLiteDatabase.CREATE_IF_NECESSARY,
        // Android ka default handler kharab database MITA deta hai; hum use alag rakhte hain
        DatabaseErrorHandler { bad -> try { bad.close() } catch (_: Throwable) { }; file.renameTo(File(file.path + ".corrupt-" + System.currentTimeMillis())) })

    override fun exec(sql: String, args: List<Any>) {
        if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args.toTypedArray())
    }

    override fun query(sql: String, args: List<Any>): List<List<String>> =
        db.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c ->
            val out = ArrayList<List<String>>()
            while (c.moveToNext()) out.add(List(c.columnCount) { c.getString(it).orEmpty() })
            out
        }

    override fun <T> tx(block: () -> T): T {
        db.beginTransaction()
        try { val r = block(); db.setTransactionSuccessful(); return r } finally { db.endTransaction() }
    }

    override fun close() = db.close()
}
