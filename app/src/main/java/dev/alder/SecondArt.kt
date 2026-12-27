package dev.alder

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * A film's other picture, for a small place on a page that its wide picture [art] fills. It comes from [more], when there
 * is one that shows something else than [art] and [stills], which follow on the page. If not, it's the last of [stills]
 * that isn't [art] again. Empty when there's no other picture, null when that can't be told now. [small] is a small copy
 * ([ALIKE_W] × [ALIKE_H]).
 */
internal fun secondPicture(art: String, stills: List<String>, more: List<String>, small: (String) -> IntArray?): String? {
    val main = small(art) ?: return null
    val page = stills.mapNotNull { url -> small(url)?.let { url to it } }
    return more.firstOrNull { url -> small(url)?.let { new -> !alike(new, main) && page.none { alike(new, it.second) } } == true }
        ?: page.lastOrNull { !alike(it.second, main) }?.first
        ?: ""
}

/** The other pictures of films ([secondPicture]). Found once and kept on this TV, so a film always has the same one. */
internal object SecondArt {
    private const val KEPT = 500
    private const val AGAIN_MS = 5 * 60_000L
    private val pool = Images.newestFirst(1)
    private val main = Handler(Looper.getMainLooper())
    private val found = ConcurrentHashMap<String, String>()
    private val failed = ConcurrentHashMap<String, Long>()

    /** Empty: there's none. Null: not looked for yet, or no answer the last time, a while ago. */
    fun known(id: String): String? =
        found[id] ?: "".takeIf { failed[id]?.let { SystemClock.elapsedRealtime() - it < AGAIN_MS } == true }

    /** [done] runs on the main thread, once [known] has an answer. */
    fun find(c: Context, id: String, art: String, done: () -> Unit) {
        val app = c.applicationContext
        pool.execute {
            if (known(id) == null) runCatching { kept(app, id, art) ?: look(app, id, art) }.getOrNull().let {
                if (it != null) found[id] = it else failed[id] = SystemClock.elapsedRealtime()
            }
            main.post(done)
        }
    }

    // Kept with the wide picture it was compared to: with another one it's looked for again.
    private fun kept(app: Context, id: String, art: String): String? =
        prefs(app).getString(id, null)?.split("\n")?.takeIf { it.size == 2 && it[0] == art }?.get(1)

    private fun look(app: Context, id: String, art: String): String? {
        val extras = Tmdb.extras(id, "movie") ?: return null
        val answer = secondPicture(art, extras.stills, extras.more, ::small) ?: return null
        if (answer.isNotEmpty()) prefs(app).run {
            if (all.size >= KEPT) edit().clear().apply()
            edit().putString(id, "$art\n$answer").apply()
        }
        return answer
    }

    fun forget(c: Context) { found.clear(); failed.clear(); prefs(c).edit().clear().apply() }

    private fun prefs(app: Context) = app.getSharedPreferences("second_art", Context.MODE_PRIVATE)

    private fun small(url: String): IntArray? = runCatching {
        val bytes = Http.bytes(Images.sized(url, 780).replace("/t/p/w780/", "/t/p/w300/"), strict = true)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        samplePixels(bitmap, ALIKE_W, ALIKE_H).also { bitmap.recycle() }
    }.getOrNull()
}
