package com.sara.assistant

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.content.Intent
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/** ULTRON ki banayi websites: files app ke andar, aur chhota local server (127.0.0.1) jis se Chrome unhe khol sake. */
object Sites {
    private const val PORT = 8765
    @Volatile private var server: ServerSocket? = null
    @Volatile var port = PORT

    fun dir(ctx: Context): File = File(ctx.filesDir, "sites").also { it.mkdirs() }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun clean(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(40).ifEmpty { "site" }

    fun save(ctx: Context, n: String, html: String) {
        ActivityLog.file("save", "$n/index.html")
        val d = File(dir(ctx), n)
        d.mkdirs()
        File(d, "index.html").writeText(html, Charsets.UTF_8)
    }

    /** Files app (Documents/ULTRON) mein nazar aane wali copy. Khali = nahi ban saki. */
    fun savePublic(ctx: Context, n: String, html: String): String {
        if (Build.VERSION.SDK_INT < 29) return ""
        return try {
            val cv = ContentValues()
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "$n.html")
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/html")
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Documents/ULTRON")
            val uri = ctx.contentResolver.insert(MediaStore.Files.getContentUri("external"), cv) ?: return ""
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(html.toByteArray(Charsets.UTF_8)) }
            "Documents/ULTRON/$n.html"
        } catch (e: Exception) { "" }
    }

    /** Naam se website dhoondho (bilkul / milta julta). Khali naam = sabse nayi. */
    fun resolve(ctx: Context, name: String): String? {
        val all = list(ctx).map { it.name }
        if (all.isEmpty()) return null
        if (name.isBlank()) return all.first()
        val c = clean(name)
        return all.firstOrNull { it == c } ?: all.firstOrNull { it.contains(c) || c.contains(it) }
    }

    fun read(ctx: Context, n: String): String? {
        val f = File(File(dir(ctx), n), "index.html")
        return if (f.isFile) f.readText(Charsets.UTF_8) else null
    }

    /** Wahi website badalna (naya nahi). Purani copy index.prev.html mein. null = theek, warna error */
    fun update(ctx: Context, n: String, html: String): String? {
        ActivityLog.file("update", "$n/index.html")
        val f = File(File(dir(ctx), n), "index.html")
        if (!f.isFile) return "website '$n' nahi mili"
        return try {
            f.copyTo(File(f.parentFile, "index.prev.html"), true)
            f.writeText(html, Charsets.UTF_8)
            null
        } catch (e: Exception) { "save nahi hui: ${e.message}" }
    }

    /** Ek hissa dhoond kar badalna. "OK" ya "ERR: ..." */
    fun patch(ctx: Context, n: String, find: String, repl: String): String {
        ActivityLog.file("patch", "$n/index.html")
        val html = read(ctx, n) ?: return "ERR: website '$n' nahi mili"
        if (find.isEmpty()) return "ERR: find text khali hai"
        var idx = 0
        var c = 0
        while (true) { idx = html.indexOf(find, idx); if (idx < 0) break; c++; idx += find.length }
        if (c == 0) return "ERR: ye text file mein nahi mila. read_website se sahi hissa copy karo."
        if (c > 1) return "ERR: ye text $c jagah hai. Thoda lamba, unique hissa do."
        val e = update(ctx, n, html.replace(find, repl))
        return e ?: "OK"
    }

    fun saveImage(ctx: Context, n: String, bmp: android.graphics.Bitmap, base: String): String {
        val d = File(File(dir(ctx), n), "images")
        d.mkdirs()
        val fname = clean(base).take(30) + "-" + (System.currentTimeMillis() % 100000) + ".jpg"
        File(d, fname).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
        return "images/$fname"
    }

    /** Website ko installable app (PWA) banana: manifest + service worker + icons. */
    fun makePwa(ctx: Context, n: String, title: String) {
        val d = File(dir(ctx), n)
        val safe = title.replace("\\", "").replace("\"", "'")
        File(d, "manifest.webmanifest").writeText(
            "{\"name\":\"$safe\",\"short_name\":\"${safe.take(12)}\",\"start_url\":\"./\",\"scope\":\"./\",\"display\":\"standalone\"," +
                "\"background_color\":\"#0f0c29\",\"theme_color\":\"#302b63\",\"icons\":[" +
                "{\"src\":\"icon-192.png\",\"sizes\":\"192x192\",\"type\":\"image/png\",\"purpose\":\"any\"}," +
                "{\"src\":\"icon-512.png\",\"sizes\":\"512x512\",\"type\":\"image/png\",\"purpose\":\"any\"}]}", Charsets.UTF_8)
        File(d, "sw.js").writeText(
            "const C='sara-'+'$n';self.addEventListener('install',e=>{e.waitUntil(caches.open(C).then(c=>c.addAll(['./','index.html','manifest.webmanifest','icon-192.png','icon-512.png']).catch(()=>{})));self.skipWaiting()});" +
                "self.addEventListener('activate',e=>{e.waitUntil(self.clients.claim())});" +
                "self.addEventListener('fetch',e=>{if(e.request.method!=='GET')return;e.respondWith(fetch(e.request).then(r=>{const cp=r.clone();caches.open(C).then(c=>c.put(e.request,cp));return r}).catch(()=>caches.match(e.request)))});", Charsets.UTF_8)
        for (sz in listOf(192, 512)) {
            val b = Img.logoBitmap(title, sz)
            File(d, "icon-$sz.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        var html = read(ctx, n) ?: return
        if (!html.contains("rel=\"manifest\"")) {
            val tag = "<link rel=\"manifest\" href=\"manifest.webmanifest\"><meta name=\"theme-color\" content=\"#302b63\">"
            val m = Regex("</head>", RegexOption.IGNORE_CASE).find(html)
            html = if (m != null) html.substring(0, m.range.first) + tag + html.substring(m.range.first) else tag + html
        }
        if (!html.contains("serviceWorker")) {
            val sc = "<script>if('serviceWorker' in navigator){navigator.serviceWorker.register('sw.js').catch(function(){});}</script>"
            val m = Regex("</body>", RegexOption.IGNORE_CASE).find(html)
            html = if (m != null) html.substring(0, m.range.first) + sc + html.substring(m.range.first) else html + sc
        }
        update(ctx, n, html)
    }

    // ---------------- multi-file projects ----------------
    private fun safe(ctx: Context, n: String, rel: String): File? {
        val root = File(dir(ctx), n).canonicalFile
        val f = File(root, rel).canonicalFile
        return if (f.path.startsWith(root.path + File.separator)) f else null
    }

    fun tree(ctx: Context, n: String): List<Pair<String, Long>> {
        val root = File(dir(ctx), n)
        return root.walkTopDown().filter { it.isFile && it.name != "index.prev.html" }
            .map { Pair(it.relativeTo(root).path.replace(File.separatorChar, '/'), it.length()) }.sortedBy { it.first }.toList()
    }

    fun readFile(ctx: Context, n: String, rel: String): String? {
        val f = safe(ctx, n, rel) ?: return null
        return if (f.isFile) f.readText(Charsets.UTF_8) else null
    }

    fun writeFile(ctx: Context, n: String, rel: String, content: String): Boolean {
        ActivityLog.file("write", "$n/$rel (${content.length} chars)")
        val f = safe(ctx, n, rel) ?: return false
        return try { f.parentFile?.mkdirs(); f.writeText(content, Charsets.UTF_8); true } catch (e: Exception) { false }
    }

    fun writeBitmap(ctx: Context, n: String, rel: String, bmp: android.graphics.Bitmap): Boolean {
        val f = safe(ctx, n, rel) ?: return false
        return try {
            f.parentFile?.mkdirs()
            f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
            true
        } catch (e: Exception) { false }
    }

    fun deleteFile(ctx: Context, n: String, rel: String): Boolean {
        ActivityLog.file("delete", "$n/$rel")
        val f = safe(ctx, n, rel) ?: return false
        return f.isFile && f.delete()
    }

    fun zipProject(ctx: Context, n: String): ByteArray {
        val root = File(dir(ctx), n)
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for (f in root.walkTopDown().filter { it.isFile }) {
                z.putNextEntry(ZipEntry(f.relativeTo(root).path.replace(File.separatorChar, '/')))
                z.write(f.readBytes())
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun backupDir(ctx: Context): File = File(ctx.filesDir, "site_backups").also { it.mkdirs() }

    /** Badlav se pehle poori copy (zip). Sirf aakhri 5 rakhi jati hain. */
    fun backup(ctx: Context, n: String) {
        try {
            File(backupDir(ctx), "$n-${System.currentTimeMillis()}.zip").writeBytes(zipProject(ctx, n))
            val all = backupDir(ctx).listFiles()?.filter { it.name.startsWith("$n-") }?.sortedByDescending { it.lastModified() }.orEmpty()
            for (old in all.drop(5)) old.delete()
        } catch (e: Exception) { }
    }

    /** Pichla version wapas. true = ho gaya */
    fun restore(ctx: Context, n: String): Boolean {
        val z = backupDir(ctx).listFiles()?.filter { it.name.startsWith("$n-") }?.maxByOrNull { it.lastModified() } ?: return false
        return try {
            val root = File(dir(ctx), n)
            root.deleteRecursively()
            root.mkdirs()
            ZipInputStream(z.inputStream()).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val out = File(root, e.name).canonicalFile
                    if (!out.path.startsWith(root.canonicalPath + File.separator)) continue
                    if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { zin.copyTo(it) } }
                }
            }
            z.delete()
            true
        } catch (e: Exception) { false }
    }

    fun savePublicZip(ctx: Context, n: String, data: ByteArray): String {
        if (Build.VERSION.SDK_INT < 29) return ""
        return try {
            val cv = ContentValues()
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "$n.zip")
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Documents/ULTRON")
            val uri = ctx.contentResolver.insert(MediaStore.Files.getContentUri("external"), cv) ?: return ""
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(data) }
            "Documents/ULTRON/$n.zip"
        } catch (e: Exception) { "" }
    }

    /** Local project ki preview ULTRON ke andar ke browser mein. ULTRON ki screen band ho to hi Chrome. */
    fun openPreview(ctx: Context, url: String): String {
        val r = WebAgent.preview(url)
        if (r != null) return r
        openChrome(ctx, url)
        ActivityLog.info("ULTRON screen band thi, Chrome mein khola: $url")
        return "ULTRON ki screen band thi, isliye Chrome mein khola: $url"
    }

    fun openChrome(ctx: Context, url: String) {
        val c: Context = SaraAccessibilityService.inst ?: ctx
        try {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.android.chrome").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e2: Exception) { }
        }
    }

    fun url(n: String): String = "http://localhost:$port/$n/"

    @Synchronized fun ensureServer(ctx: Context): Int {
        val cur = server
        if (cur != null && !cur.isClosed) return port
        var p = PORT
        var s: ServerSocket? = null
        while (p < PORT + 10 && s == null) {
            try { s = ServerSocket(p, 20, InetAddress.getByName("127.0.0.1")) } catch (e: Exception) { p++ }
        }
        if (s == null) return -1
        server = s
        port = p
        val sock: ServerSocket = s
        val root = dir(ctx)
        val t = Thread {
            while (!sock.isClosed) {
                try {
                    val c = sock.accept()
                    Thread { handle(c, root) }.start()
                } catch (e: Exception) { if (sock.isClosed) break }
            }
        }
        t.isDaemon = true
        t.start()
        return p
    }

    private fun mime(f: File): String = when (f.extension.lowercase()) {
        "html", "htm" -> "text/html; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "js" -> "application/javascript; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "txt", "md", "py" -> "text/plain; charset=utf-8"
        "webmanifest" -> "application/manifest+json; charset=utf-8"
        "ico" -> "image/x-icon"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "mp3" -> "audio/mpeg"
        "mp4" -> "video/mp4"
        "xml" -> "application/xml; charset=utf-8"
        "csv" -> "text/csv; charset=utf-8"
        else -> "application/octet-stream"
    }

    private fun handle(c: Socket, root: File) {
        try {
            c.soTimeout = 5000
            val rd = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val line = rd.readLine() ?: return
            while (true) { val l = rd.readLine() ?: break; if (l.isEmpty()) break }
            val parts = line.split(" ")
            var path = if (parts.size > 1) Uri.decode(parts[1].substringBefore('?').substringBefore('#')) else "/"
            if (path.endsWith("/")) path += "index.html"
            var f = File(root, path.trimStart('/')).canonicalFile
            if (f.isDirectory) f = File(f, "index.html")
            val out = c.getOutputStream()
            if (!f.path.startsWith(root.canonicalPath + File.separator) || !f.isFile) {
                val b = "404 - file nahi mili".toByteArray(Charsets.UTF_8)
                out.write(("HTTP/1.1 404 Not Found\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(b)
            } else {
                val data = f.readBytes()
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: ${mime(f)}\r\nContent-Length: ${data.size}\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(data)
            }
            out.flush()
        } catch (e: Exception) {
        } finally {
            try { c.close() } catch (e: Exception) { }
        }
    }
}
