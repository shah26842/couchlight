package dev.alder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Posters and backgrounds: downloaded off the main thread, scaled down to the size shown, kept in memory. */
object Images {
    // Hardware bitmaps live in graphics memory, not the Java heap; the heap limit (192 MB on the test TV) only scales
    // the budget to the device, so switching pages shows them from memory. Full-screen art (8 MB a picture at 1080p) has a store of its own: sharing one, a few arts pushed out every poster,
    // so a page seen a moment ago drew blank tiles again. Posters: a quarter (48 MB here, about three pages); art: a
    // sixth (32 MB, the art on screen, the one fading out and the neighbours fetched ahead).
    private fun store(budget: Long) = object : LruCache<String, Bitmap>(budget.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    // On API 23-25 bitmaps live in the Java heap instead of GPU memory, so halve the cache share there.
    private val softwareBitmaps = android.os.Build.VERSION.SDK_INT < 26
    private val cards = store(Runtime.getRuntime().maxMemory() / if (softwareBitmaps) 8 else 4)
    private val screens = store(Runtime.getRuntime().maxMemory() / if (softwareBitmaps) 12 else 6)
    private fun cache(widthPx: Int) = if (widthPx > 1000) screens else cards
    // Home asks only for posters near the screen and lets far ones go, so this pool and cache stay small.
    /** Threads in the card pool: the first this many requests start at once, ahead of the newest-first queue. */
    const val THREADS = 8
    private val pool = newestFirst(THREADS)
    // The picture on screen right now (the full-screen art, a logo) skips the queue of cards loading behind it.
    private val urgentPool = newestFirst(2)
    // Art fetched ahead for where the remote may go next never holds up the cards on screen.
    private val aheadPool = newestFirst(2)

    /**
     * The latest request first: after racing along a row, the cards the remote stopped on load before the ones it
     * passed (which mostly turn out stale and are skipped).
     */
    fun newestFirst(threads: Int) = ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS,
        object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = offerFirst(e) },
        // Decoding is background work: the four slow cores go to the main thread and RenderThread first.
        { r -> Thread { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() } })
    private val main = Handler(Looper.getMainLooper())

    // Logos straight from MetaHub (Stremio's image server) by IMDb id, so a card's logo doesn't wait for its details.
    fun logoFor(id: String) = id.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/logo/medium/${it.substringBefore(':')}/img" }

    /**
     * Shows [url] in [into]; [done] runs once it's showing (right away when cached), for fading it in. When [url] is
     * missing or won't load, [orElse] is shown instead (an episode without a working still gets the series' art), or
     * else [failed] runs. Until then a copy in another size stands in for it, if there's one in memory.
     */
    fun load(
        url: String?, into: ImageView, widthPx: Int, orElse: String? = null, urgent: Boolean = false, look: Look? = null,
        failed: (() -> Unit)? = null, done: (() -> Unit)? = null,
    ) {
        if (url == null) {
            if (orElse != null) load(orElse, into, widthPx, look = look, failed = failed, done = done)
            else { into.tag = null; into.setImageDrawable(null); failed?.invoke() }
            return
        }
        into.tag = url
        into.setImageDrawable(null)
        val key = key(url, widthPx, look)
        cache(widthPx).get(key)?.let { into.setImageBitmap(it); done?.invoke(); return }
        copy(url, look)?.let { // from another page, in another size
            into.setImageBitmap(it)
            if (look == null && serves(it.width, widthPx)) { done?.invoke(); return }
            if (look?.name == LOGO) done?.invoke() // so that the title in words doesn't show through it
        }
        (if (urgent) urgentPool else pool).execute {
            if (into.tag != url) return@execute // the view moved on (scrolled away, another title) while this waited
            val bitmap = bitmap(url, widthPx, look)
            if (bitmap == null) {
                main.post { if (into.tag == url) { if (orElse != null) load(orElse, into, widthPx, look = look, failed = failed, done = done) else failed?.invoke() } }
                return@execute
            }
            main.post { if (into.tag == url) { into.setImageBitmap(bitmap); done?.invoke() } }
        }
    }

    /**
     * Fetches [url] into the cache ahead of time, so the next card's art is ready the moment it's focused. [urgent]
     * for the picture about to fill the screen (Home's first title at launch).
     */
    fun prefetch(url: String?, widthPx: Int, urgent: Boolean = false, look: Look? = null) {
        if (cache(widthPx).get(key(url ?: return, widthPx, look)) != null) return
        (if (urgent) urgentPool else aheadPool).execute { bitmap(url, widthPx, look) }
    }

    /** Fetches [pictures], each in its width, and does [then] when all of them are there or can't be had. */
    fun gather(pictures: List<Pair<String, Int>>, then: () -> Unit) {
        if (pictures.isEmpty()) return then()
        val left = java.util.concurrent.atomic.AtomicInteger(pictures.size)
        for ((url, widthPx) in pictures) pool.execute { bitmap(url, widthPx); if (left.decrementAndGet() == 0) main.post(then) }
    }

    /**
     * Something painted into a picture once, as it's decoded, instead of drawn over it every frame: [paint] gets the
     * picture as decoded (software, [widthPx] wide) and returns what to show. [name] keeps its copies apart from plain ones.
     */
    class Look(val name: String, val paint: (Bitmap) -> Bitmap)
    val blurred = Look("blurred") { src -> frost(src).also { if (it !== src) src.recycle() } }

    private val inFlight = ConcurrentHashMap<String, FutureTask<Bitmap?>>()

    /**
     * The picture at this size: from memory, or downloaded and decoded once however many ask at the same time (a
     * prefetch and then the view it was for wait on the same work instead of doing it twice).
     */
    private fun bitmap(url: String, widthPx: Int, look: Look? = null): Bitmap? {
        val key = key(url, widthPx, look)
        cache(widthPx).get(key)?.let { return it }
        val mine = FutureTask {
            runCatching {
                val copy = copy(url)?.takeIf { it.width >= minOf(widthPx, SHARP) }
                if (look == null) copy?.takeIf { serves(it.width, widthPx) } ?: decode(Http.bytes(sized(url, widthPx)), widthPx)
                else (copy?.copy(Bitmap.Config.ARGB_8888, false) ?: decode(Http.bytes(sized(url, widthPx)), widthPx, Bitmap.Config.ARGB_8888)?.also { if (widthPx > SHARP) leave(url, look, it) })
                    ?.also { if (widthPx > SHARP) ClearArt.look(url, it) }?.let(look.paint)
            }.getOrNull()?.also { cache(widthPx).put(key, it); remember(url, look, it) }
        }
        val task = inFlight.putIfAbsent(key, mine) ?: mine
        if (task === mine) try { mine.run() } finally { inFlight.remove(key) }
        return runCatching { task.get() }.getOrNull()
    }

    /** For testing: as if no title's pictures had ever been on this TV. Call off the main thread. */
    fun reset(c: Context) {
        Slices.forget(c)
        OpenArt.forget(c)
        SecondArt.forget(c)
        ClearArt.forget(c)
        Http.forget { "\"backdrops\"" in it || "\"movie_results\"" in it } // what TMDB said about them
        runCatching { android.net.http.HttpResponseCache.getInstalled()?.delete() }
        keepOnDisk(c)
        cards.evictAll()
        screens.evictAll()
        copies.clear()
    }

    /** Downloaded pictures (and anything else whose server allows it) stay on this TV. */
    fun keepOnDisk(c: Context) = android.net.http.HttpResponseCache.install(java.io.File(c.cacheDir, "http"), 250L * 1024 * 1024)

    /**
     * The largest copy of the picture at [url] that's in memory now, whatever page it was fetched for: something to show
     * until the right one is there. Never one that something was painted into, or that was blurred for a reason. A [look]
     * that only makes a logo light has copies of its own.
     */
    fun copy(url: String, look: Look? = null): Bitmap? = kind(look)?.let { copies[smallImageUrl(url) + it]?.get() }

    private fun kind(look: Look?) = when (look?.name) { null, "plain" -> ""; LOGO -> "#$LOGO"; else -> null }

    private val copies = ConcurrentHashMap<String, WeakReference<Bitmap>>() // by the address of the smallest one

    private fun remember(url: String, look: Look?, bitmap: Bitmap) {
        val name = smallImageUrl(url) + (kind(look) ?: return)
        if (copies.size > 2_000) copies.values.removeAll { it.get() == null }
        if ((copies[name]?.get()?.width ?: 0) < bitmap.width) copies[name] = WeakReference(bitmap)
    }

    /** A wide picture that a page paints over would be lost for the next page: a small copy of it stays. */
    private fun leave(url: String, look: Look, src: Bitmap) {
        if (kind(look) != null || copy(url) != null) return
        val small = Bitmap.createScaledBitmap(src, LEFT, maxOf(1, LEFT * src.height / src.width), true)
        if (small === src) return
        small.toGpu().let { cards.put(key(url, LEFT), it); remember(url, null, it) }
    }

    /** Has [url] downloaded for a page that may come next, without the memory that a decoded picture takes. */
    fun warm(url: String?, widthPx: Int) {
        if (url != null && copies[smallImageUrl(url)]?.get()?.let { it.width >= widthPx } != true) aheadPool.execute { runCatching { Http.bytes(sized(url, widthPx)) } }
    }

    fun cached(url: String, widthPx: Int, look: Look? = null) = cache(widthPx).get(key(url, widthPx, look)) != null

    /**
     * [src] frosted for glass, as Plume does it: shrunk to [w] px wide and box-blurred twice. Works on every Android
     * version (RenderEffect needs 12), costs one pass per picture instead of a GPU blur every frame, and the tiny
     * result scales up smooth. Call off the main thread.
     */
    fun frost(src: Bitmap, w: Int = 120): Bitmap {
        val h = maxOf(1, w * src.height / src.width)
        // Hardware bitmaps can't be read back; shrink in two steps, or the result gets grainy.
        val soft = if (src.onGpu()) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val mid = Bitmap.createScaledBitmap(soft, maxOf(w, soft.width / 4), maxOf(h, soft.height / 4), true)
        if (soft !== src && soft !== mid) soft.recycle()
        val small = Bitmap.createScaledBitmap(mid, w, h, true)
        if (mid !== small) mid.recycle()
        var a = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        var b = IntArray(a.size)
        val r = 2
        repeat(2) {
            for (horizontal in listOf(true, false)) {
                val n = if (horizontal) w else h
                val lines = if (horizontal) h else w
                val step = if (horizontal) 1 else w
                val lineStep = if (horizontal) w else 1
                for (l in 0 until lines) for (i in 0 until n) {
                    var red = 0; var green = 0; var blue = 0
                    for (k in -r..r) {
                        val p = a[l * lineStep + (i + k).coerceIn(0, n - 1) * step]
                        red += p shr 16 and 255; green += p shr 8 and 255; blue += p and 255
                    }
                    val c = 2 * r + 1
                    b[l * lineStep + i * step] = (255 shl 24) or (red / c shl 16) or (green / c shl 8) or (blue / c)
                }
                val t = a; a = b; b = t
            }
        }
        val out = if (small.isMutable) small else small.copy(Bitmap.Config.ARGB_8888, true).also { small.recycle() }
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * MetaHub (Stremio's image server) serves small, medium and large copies, and Stremio's catalogs and library point
     * at the small poster (about 150 px) and medium background (about 1000 px): soft on a TV once stretched. The large
     * copy is asked for instead, and the decode below scales it to the size shown.
     */
    fun sharp(url: String) = sharpImageUrl(url)

    /** The 16:9 art MetaHub keeps for an IMDb title, for places that have no art of their own (Watch Next). */
    fun backgroundFor(id: String) = id.takeIf { it.startsWith("tt") }?.let { ClearArt.of("https://images.metahub.space/background/large/${it.substringBefore(':')}/img") }

    fun sized(url: String, widthPx: Int) = sizedImageUrl(url, widthPx)

    // One copy per size: a card's small copy must never stand in for the full-screen art (it would be blurry).
    private fun key(url: String, widthPx: Int, look: Look? = null) = "$url#$widthPx" + (look?.name?.let { "#$it" } ?: "")

    private fun decode(bytes: ByteArray, widthPx: Int, config: Bitmap.Config = GPU_BITMAP): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= widthPx) sample *= 2
        // Then scaled to exactly the width shown: a card's poster halved from 780 px was still 390 px for a 248 px card,
        // two and a half times the memory.
        val sampled = bounds.outWidth / sample
        // Decoded straight into GPU memory, here in the background. Otherwise the upload happens in the frame that first
        // shows the picture, and that frame drops: the only jank left when moving along a row.
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
            if (sampled > widthPx) { inScaled = true; inDensity = sampled; inTargetDensity = widthPx }
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}

private val tmdb = Regex("""(image\.tmdb\.org/t/p/)(original|w1280)/""")
private val metahub = Regex("""(images\.metahub\.space/(?:poster|background)/)(small|medium)/""")

internal fun sharpImageUrl(url: String) = url.replace(metahub, "$1large/")

/** Whether a copy [has] px wide is as good as one made for [wanted] px: not smaller, and not so large that it flickers when it's shrunk. */
internal fun serves(has: Int, wanted: Int) = has >= minOf(wanted, SHARP) && has <= 2 * wanted

private const val SHARP = 1_280 // px: as wide as TMDB's pictures are asked for at most
private const val LEFT = 640 // px: the copy of a wide picture that stays when a page paints over it
internal const val LOGO = "light-logo"
private const val TINY_PX = 300 // as wide as the smallest copies are
private val anyTmdb = Regex("""(image\.tmdb\.org/t/p/)(original|w1280|w780|w500)/""")
private val anyMetahub = Regex("""(images\.metahub\.space/(?:poster|background)/)(small|medium|large)/""")

/** The copy that comes soonest, 300 px wide or a little more: to look for faces in, or to show out of focus. MetaHub's others are up to 30 times as big. */
internal fun smallImageUrl(url: String) = url.replace(anyMetahub, "$1small/").replace(anyTmdb, "$1w342/")

/**
 * TMDB serves every picture in a few widths: a card needs the 780 px copy, full-screen art the 1280 px one (as NuvioTV
 * asks). Never the original: at 2-3 MB and 3840 px it took long to decode on the TV and filled the disk cache, pushing
 * posters out so they downloaded again.
 */
internal fun sizedImageUrl(url: String, widthPx: Int) = if (widthPx <= TINY_PX) smallImageUrl(url) else
    sharpImageUrl(url).replace(tmdb, "$1${if (widthPx <= 780) "w780" else "w1280"}/")
