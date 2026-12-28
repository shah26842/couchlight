package dev.alder

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/** Plain HTTP for Stremio's API, addons and images. Every call blocks, so run them off the main thread. */
object Http {
    init {
        // Android keeps five connections to a server open for the next request. Pictures come eight and more at a time, and
        // setting up a new connection takes longer than most of them.
        if (System.getProperty(KEPT_OPEN) == null) System.setProperty(KEPT_OPEN, "16")
    }

    private const val KEPT_OPEN = "http.maxConnections"
    private val knocking = java.util.concurrent.Executors.newCachedThreadPool()

    /** Opens [count] connections to the server of [url] ahead of the first pictures. */
    fun knock(url: String, count: Int) = repeat(count) {
        knocking.execute {
            runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.requestMethod = "HEAD"
                c.setRequestProperty("User-Agent", userAgent)
                c.connectTimeout = 5_000
                c.readTimeout = 5_000
                c.responseCode
                (if (c.responseCode < 400) c.inputStream else c.errorStream)?.close()
            }
        }
    }

    /**
     * Answers kept on disk (title details, catalogs, the library, the addon list), so a screen can draw from last time
     * at once and refresh behind it, as Netflix and NuvioTV do. Set once at start; null keeps nothing.
     */
    var saved: File? = null
        set(dir) {
            field = dir
            dir?.mkdirs()
            trim()
        }

    /** Set once at start with the app's version. */
    var userAgent = "Alder"

    /** [strict]: an error answer throws [HttpError] even when its body is JSON (add-ons, not Stremio's API, read so). */
    fun get(url: String, keep: Boolean = false, timeoutMs: Int = 20_000, strict: Boolean = false, headers: Map<String, String> = emptyMap()): String =
        text(url, null, keep, timeoutMs, strict, headers)

    fun post(url: String, json: String, keep: Boolean = false, timeoutMs: Int = 20_000, headers: Map<String, String> = emptyMap()): String =
        text(url, json, keep, timeoutMs, false, headers)

    /** A file too big to hold in memory, read as it comes; close it after. An error answer throws [HttpError]. */
    fun stream(url: String): java.io.InputStream {
        val c = URL(url).openConnection() as HttpURLConnection
        c.useCaches = false
        c.setRequestProperty("User-Agent", userAgent)
        c.connectTimeout = 10_000
        c.readTimeout = 60_000
        val code = c.responseCode
        if (code != 200) throw HttpError(code)
        return c.inputStream
    }

    private val coming = ConcurrentHashMap<String, FutureTask<Pair<Int, ByteArray>>>()

    /**
     * A picture, or another small file. Whoever asks for one that's on its way waits for that, so it never comes twice.
     * [strict]: an error answer throws [HttpError] instead of handing back its page.
     */
    fun bytes(url: String, strict: Boolean = false): ByteArray {
        val mine = FutureTask { request(url, null, cache = true) }
        val task = coming.putIfAbsent(url, mine) ?: mine
        if (task === mine) try { mine.run() } finally { coming.remove(url) }
        val (code, body) = try { task.get() } catch (e: ExecutionException) { throw e.cause ?: e }
        return if (strict && code >= 400) throw HttpError(code) else body
    }

    /** Whether there's something at [url], without fetching it; null when that can't be told now. */
    fun exists(url: String): Boolean? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "HEAD"
        c.setRequestProperty("User-Agent", userAgent)
        c.connectTimeout = 5_000
        c.readTimeout = 5_000
        val code = c.responseCode
        (if (code < 400) c.inputStream else c.errorStream)?.close() // hands the connection back for the next one
        when (code) {
            in 200..299 -> true
            // Some servers only answer a real request, and call anything else missing.
            404, 410 -> try { bytes(url, strict = true); true } catch (e: HttpError) { if (e.code == 404 || e.code == 410) false else null }
            else -> null
        }
    }.getOrNull()

    private fun text(url: String, json: String?, keep: Boolean, timeoutMs: Int = 20_000, strict: Boolean = false, headers: Map<String, String> = emptyMap()): String {
        val (code, body) = request(url, json, cache = false, timeoutMs, headers)
        val text = String(body, Charsets.UTF_8)
        // Stremio's API answers errors as JSON (read by the caller); anything else failed is an error page: say the code.
        if (code >= 400 && (strict || !text.trimStart().startsWith("{"))) throw HttpError(code)
        // A closed or moved add-on often sends its host's web page (a redirect followed to docs or a parking page).
        if (strict && text.trimStart().startsWith("<")) throw WebPageAnswer()
        return text.also { if (keep && code < 400) keep(url, json, it) }
    }

    /** The last answer kept for this request, or null. Never touches the network. */
    fun savedAnswer(url: String, json: String? = null, maxAgeMs: Long? = null): String? =
        file(url, json)?.takeIf {
            it.exists() && (maxAgeMs == null || System.currentTimeMillis() - it.lastModified() <= maxAgeMs)
        }?.let { runCatching { it.readText() }.getOrNull() }

    /** Keeps [body] as the answer to this request, for [savedAnswer] next time. */
    fun keep(url: String, json: String?, body: String) {
        val f = file(url, json) ?: return
        // Each write has its own temporary file: two threads keeping the same answer must not mix their bytes.
        runCatching { File.createTempFile(f.name, ".tmp", f.parentFile).apply { writeText(body); if (!renameTo(f)) delete() } }
    }

    /**
     * Forgets every kept answer. Used when a profile is removed: its library, addon list and personal addons' answers
     * (their URLs carry tokens) aren't told apart by name, so all go, and the other profiles fetch theirs again once.
     */
    fun forget() {
        saved?.listFiles()?.forEach { it.delete() }
    }

    /** Forgets the kept answers that say [what]. */
    fun forget(what: (String) -> Boolean) {
        saved?.listFiles()?.forEach { f -> if (runCatching { what(f.readText()) }.getOrDefault(false)) f.delete() }
    }

    // Named by a hash of the request: urls carry addon settings and the body an auth key, so neither is a file name.
    private fun file(url: String, json: String?): File? {
        val dir = saved ?: return null
        val hash = MessageDigest.getInstance("SHA-1").digest((url + "\n" + (json ?: "")).toByteArray())
        return File(dir, hash.joinToString("") { "%02x".format(it) })
    }

    // ponytail: one pass at start, oldest first, down to 60 MB; an index would only matter for far bigger caches.
    private fun trim() {
        val files = saved?.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= 60L * 1024 * 1024) break
            total -= f.length()
            f.delete()
        }
    }

    // No disconnect(): a response read to the end and closed hands its connection back for the next request to the same
    // host. Disconnecting threw it away, so every picture paid a fresh TCP and TLS handshake first.
    // [cache]: pictures only. The response cache kept an addon's 404 and, revalidated with a 304, served it forever
    // (AIOMetadata's movie search); answers have their own copy in [saved].
    private fun request(url: String, json: String?, cache: Boolean, timeoutMs: Int = 20_000, headers: Map<String, String> = emptyMap()): Pair<Int, ByteArray> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.useCaches = cache
        // Not Android's "Dalvik/2.1.0": some add-ons behind Cloudflare answer that with a challenge page.
        c.setRequestProperty("User-Agent", userAgent)
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.connectTimeout = minOf(10_000, timeoutMs)
        c.readTimeout = timeoutMs
        if (json != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(json.toByteArray()) }
        }
        // Stremio's API puts its JSON error in the body of a failed response too, so read it either way.
        val code = c.responseCode
        val stream = (if (code < 400) c.inputStream else c.errorStream) ?: throw HttpError(code)
        return code to stream.use { it.readLimited(MAX_ANSWER) }
    }

    private const val MAX_ANSWER = 64 * 1024 * 1024 // more than any catalog; a bigger answer is a fault, not data
}

/** An add-on answered with a web page, not JSON: it has usually moved or closed. */
class WebPageAnswer : IOException("web page, not JSON")

/** A failed answer, with its status code: 401 and 403 from an add-on usually mean an expired key or account. */
class HttpError(val code: Int) : IOException("HTTP $code")

/** Reads to the end, or fails past [max] bytes: a broken or hostile server can't fill the TV's memory. */
internal fun java.io.InputStream.readLimited(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val n = read(buf)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > max) throw IOException("answer larger than $max bytes")
        out.write(buf, 0, n)
    }
}
