package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Store ki poori halat. rejected = na padhe ja sakne wale records, jo zaya nahi kiye jate. */
class MemoryData(
    val records: MutableList<MemoryRecord> = mutableListOf(),
    val rejected: MutableList<String> = mutableListOf(),
    var migration: Int = 0
)

/**
 * aira_memory.json: versioned, atomic (tmp + fsync + rename), ek pichli copy (.bak) ke saath.
 * Pure JVM: Android par depend nahi, is liye unit test ho sakta hai.
 */
class MemoryStore(val dir: File) {
    companion object {
        const val FILE = "aira_memory.json"
        const val MAX_RECORDS = 3000   // Backup 6 MB se bari file chhor deta hai
    }

    private val file = File(dir, FILE)
    private val bak = File(dir, "$FILE.bak")

    /** Aakhri load/save ka masla; "" = theek. */
    @Volatile var problem: String = ""
        private set

    @Synchronized fun <T> read(block: (MemoryData) -> T): T = block(load())

    /** block ke baad hi disk par likhta hai. IOException upar jati hai, purani file salamat rehti hai. */
    @Synchronized fun <T> write(purge: Boolean = false, block: (MemoryData) -> T): T {
        val data = load()
        if (problem.startsWith("newer")) throw IOException("memory file naye app version ki hai; write band")
        val out = block(data)
        save(data, purge)
        return out
    }

    private fun parse(text: String): MemoryData? {
        return try {
            val o = JSONObject(text)
            if (o.optInt("schema", -1) < 1) return null
            val d = MemoryData(migration = o.optInt("migration", 0))
            val a = o.getJSONArray("records")
            val seen = HashSet<String>()
            for (i in 0 until a.length()) {
                val raw = a.optJSONObject(i)
                val r = raw?.let { MemoryRecord.fromJson(it) }
                if (r != null && seen.add(r.id)) d.records.add(r) else d.rejected.add(a.opt(i).toString())
            }
            d.rejected.addAll(o.strings("rejected"))
            d
        } catch (e: Exception) { null }
    }

    private fun load(): MemoryData {
        if (!file.exists()) {
            val recovered = if (bak.exists()) parse(bak.readText()) else null
            problem = ""
            return recovered ?: MemoryData()
        }
        val text = file.readText()   // IO error upar jaye: khali samajh kar overwrite nahi karna
        val data = parse(text)
        if (data != null) {
            problem = if (JSONObject(text).optInt("schema") > MemoryRecord.SCHEMA) "newer schema" else ""
            return data
        }
        // kharab file: alag rakho, pichli achhi copy se uthao
        file.renameTo(File(dir, "$FILE.corrupt-" + System.currentTimeMillis()))
        val recovered = if (bak.exists()) parse(bak.readText()) else null
        problem = if (recovered != null) "corrupt file; pichli copy se wapas li" else "corrupt file alag rakh di"
        return recovered ?: MemoryData()
    }

    private fun save(d: MemoryData, purge: Boolean) {
        val a = JSONArray()
        d.records.forEach { a.put(it.toJson()) }
        val text = JSONObject().put("schema", MemoryRecord.SCHEMA).put("migration", d.migration)
            .put("records", a).put("rejected", JSONArray(d.rejected)).toString()
        dir.mkdirs()
        if (file.exists() && !purge) file.copyTo(bak, overwrite = true)
        atomicWrite(file, text)
        // delete ke baad purana mawaad .bak mein bhi na rahe
        if (purge) atomicWrite(bak, text)
    }

    private fun atomicWrite(target: File, text: String) {
        val tmp = File(dir, target.name + ".tmp")
        FileOutputStream(tmp).use { it.write(text.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Sab kuch mitao (corrupt copies bhi). */
    @Synchronized fun wipeFiles() {
        dir.listFiles()?.filter { it.name.startsWith(FILE) }?.forEach { it.delete() }
        problem = ""
    }
}
