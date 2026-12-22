package com.sara.assistant

import java.io.File
import java.sql.DriverManager

/** Asli SQLite (sqlite-jdbc) SqlDb ke peechhe. */
fun testDb(file: File): SqlDb {
    Class.forName("org.sqlite.JDBC")
    val c = DriverManager.getConnection("jdbc:sqlite:" + file.path)
    return object : SqlDb {
        private var depth = 0
        private fun prepare(sql: String, args: List<Any>) = c.prepareStatement(sql).apply { args.forEachIndexed { i, a -> setObject(i + 1, a) } }
        override fun exec(sql: String, args: List<Any>) { prepare(sql, args).use { it.execute() } }
        override fun query(sql: String, args: List<Any>): List<List<String>> = prepare(sql, args).use { st ->
            st.executeQuery().use { r ->
                val out = ArrayList<List<String>>()
                val n = r.metaData.columnCount
                while (r.next()) out.add((1..n).map { r.getString(it).orEmpty() })
                out
            }
        }
        override fun <T> tx(block: () -> T): T {
            if (depth++ == 0) c.autoCommit = false
            var ok = false
            try { val v = block(); ok = true; return v }
            finally { if (--depth == 0) { if (ok) c.commit() else c.rollback(); c.autoCommit = true } }
        }
        override fun close() = c.close()
    }
}
