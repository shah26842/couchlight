package dev.alder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

private const val EDGE = 9 // px: the stretch of a line in which an edge is looked for
private const val STEEP = 48 // of 255: less than that from its darkest to its lightest pixel isn't an edge
private const val EVERY = 6 // lines
private const val EDGES = 100 // fewer than that don't tell anything
internal const val SOFT = 720 // px of detail: below that a picture looks blurred across a whole TV
private const val BETTER = 1.25f // times the detail: less than that isn't worth another picture

/**
 * How many pixels of its width a picture really has detail for, whatever its size: a small one that somebody made larger
 * has as many as before. On a sharp edge the light changes within a pixel or two, on a blurred one over many. Null when
 * the picture has too few edges to tell. [line] fills in the pixels of one line.
 */
internal fun detailOf(width: Int, height: Int, line: (y: Int, into: IntArray) -> Unit): Int? {
    val pixels = IntArray(width)
    val steps = IntArray(101) // how many edges have so many percent of their change in one step
    var edges = 0
    for (y in 2 until height - 2 step EVERY) {
        line(y, pixels)
        var x = 0
        while (x + EDGE <= width) {
            var last = -1; var low = 255; var high = 0; var most = 0
            for (i in x until x + EDGE) {
                val p = pixels[i]
                val light = ((p shr 16 and 255) * 2 + (p shr 8 and 255) * 5 + (p and 255)) shr 3
                if (light < low) low = light
                if (light > high) high = light
                if (last >= 0) most = maxOf(most, if (light > last) light - last else last - light)
                last = light
            }
            if (high - low >= STEEP) { steps[most * 100 / (high - low)]++; edges++ }
            x += EDGE
        }
    }
    if (edges < EDGES) return null
    // Much of any good picture is out of focus on purpose, so its sharpest fifth counts.
    var left = edges / 5
    val sharp = (100 downTo 0).first { left -= steps[it]; left < 0 }
    return sharp * width / 100
}

/**
 * The picture to show instead of a soft one with [own] detail: the first of [others] that's sharp, or else the best one
 * if it's a good deal better. Null when there's none, and the soft one stays. [detail] is asked for as few as possible.
 */
internal fun clearer(own: Int, others: List<String>, detail: (String) -> Int?): String? {
    val enough = own * BETTER
    var best: Pair<String, Int>? = null
    for (url in others) {
        val has = detail(url) ?: continue
        if (has < enough) continue
        if (has >= SOFT) return url
        if (has > (best?.second ?: 0)) best = url to has
    }
    return best?.first
}

/** What names a wide picture whatever the size it's asked for in; null for one from a place that doesn't name them. */
internal fun artName(url: String): String? {
    val cut = url.lastIndexOf('/')
    return when {
        url.startsWith("https://image.tmdb.org/t/p/") -> url.substring(cut)
        url.startsWith("https://images.metahub.space/background/") -> url.substring(url.lastIndexOf('/', cut - 1))
        else -> null
    }
}

/**
 * Wide pictures too soft for a whole TV, and the one that a title shows instead. Every picture is looked at as it's shown
 * for the first time. The answer is kept on this TV, and every page goes by it.
 */
internal object ClearArt {
    private const val KEPT = 3_000
    private const val LOOKED = 6 // other pictures of a title at most
    private const val WIDTH = 1_920 // px: as they're asked for
    private val pool by lazy { Images.newestFirst(1) }
    private val instead = ConcurrentHashMap<String, String>() // by the soft one's name; empty when there's nothing better
    private val seen: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val titles = ConcurrentHashMap<String, Pair<String, String>>() // whose picture it is: the title and its type
    @Volatile private var app: Context? = null

    fun init(c: Context) {
        app = c.applicationContext
        pool.execute { prefs(c).all.forEach { (name, url) -> if (url is String) instead[name] = url } }
    }

    /** The main picture of [id] is [url]: if that's soft, another one is looked for. */
    fun belongs(url: String, id: String, type: String) {
        if (!id.startsWith("tt")) return
        if (titles.size > KEPT) titles.clear()
        titles[artName(url) ?: return] = id to type
    }

    /** [url], or the picture that takes its place. */
    fun of(url: String): String = if (instead.isEmpty()) url else artName(url)?.let(instead::get)?.ifEmpty { null } ?: url

    fun soft(url: String) = instead.isNotEmpty() && artName(url)?.let(instead::containsKey) == true

    /** [stills] without the soft ones, as long as that leaves a few to look at. */
    fun sharpOf(stills: List<String>): List<String> = stills.filterNot(::soft).takeIf { it.size >= 3 } ?: stills

    /** [picture], which can be read, is about to fill the screen. Off the main thread. */
    fun look(url: String, picture: Bitmap) {
        val name = artName(url) ?: return
        if (app == null || picture.onGpu() || picture.width < picture.height || instead.containsKey(name) || !seen.add(name)) return
        val own = detail(picture)?.takeIf { it < SOFT } ?: return
        pool.execute { runCatching { replace(name, own) }.onFailure { seen.remove(name) } }
    }

    private fun replace(name: String, own: Int) {
        val app = app ?: return
        val (id, type) = titles[name] ?: name.removeSurrounding("/", "/img").takeIf { it.startsWith("tt") }?.let { it to "" } ?: return keep(app, name, "")
        val extras = (if (type.isEmpty()) listOf("movie", "series") else listOf(if (type == "movie") type else "series")).firstNotNullOfOrNull { Tmdb.extras(id, it) }
            ?: return run { seen.remove(name) } // no network: another time
        val others = (extras.stills + extras.more).filter { artName(it) != name && !soft(it) }.take(LOOKED)
        val url = clearer(own, others) { other ->
            val bytes = Http.bytes(Images.sized(other, WIDTH))
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { picture -> detail(picture).also { picture.recycle() } }
        }
        keep(app, name, url ?: "")
        if (url == null) return
        // What was found for the picture before doesn't go with this one.
        OpenArt.forget(app, id)
        Slices.forget(app, id)
    }

    private fun detail(picture: Bitmap): Int? = detailOf(picture.width, picture.height) { y, into -> picture.getPixels(into, 0, picture.width, 0, y, picture.width, 1) }

    private fun keep(app: Context, name: String, url: String) {
        if (instead.size >= KEPT) { instead.clear(); prefs(app).edit().clear().apply() }
        instead[name] = url
        prefs(app).edit().putString(name, url).apply()
    }

    fun forget(c: Context) { instead.clear(); seen.clear(); prefs(c).edit().clear().apply() }

    private fun prefs(c: Context) = c.getSharedPreferences("clear_art", Context.MODE_PRIVATE)
}
