package dev.alder

import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

const val LETTERBOXD = "Letterboxd"

/**
 * Letterboxd's average for a film, "3.9" out of 5, from MDBList's ratings. `score` is 0–100 on every MDBList endpoint;
 * `value` is Letterboxd's own 0–5 on the single-title one but 0–10 on the batch one, so it's used only when it agrees.
 */
internal fun parseLetterboxd(json: JSONObject): String? {
    val r = json.optJSONArray("ratings").objects().firstOrNull { it.optString("source") == "letterboxd" } ?: return null
    val score = r.optDouble("score").takeIf { !it.isNaN() && it > 0 } ?: return null
    val stars = r.optDouble("value").takeIf { it in 0.0..5.0 && Math.abs(it * 20 - score) <= 2 } ?: (score / 20)
    return String.format(Locale.US, "%.1f", stars)
}

/** The ratings to show, in order, for Settings → Ratings ("imdb", "letterboxd", "both"); IMDb stands in for a missing Letterboxd. */
internal fun shownRatings(pick: String, imdb: String?, letterboxd: String?): List<Pair<String, String>> {
    val i = imdb?.takeIf { it.isNotBlank() }?.let { "IMDb" to it }
    val l = letterboxd?.let { LETTERBOXD to it }
    return when (pick) {
        "letterboxd" -> listOfNotNull(l ?: i)
        "both" -> listOfNotNull(i, l)
        else -> listOfNotNull(i)
    }
}

/** [line] with IMDb's yellow badge in place of its name before a rating. Read aloud, it's still the name. */
internal fun withBadge(line: String): CharSequence {
    val at = badgeIn(line) ?: return line
    return SpannableString(line).apply { setSpan(ImdbBadge(), at.first, at.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
}

/** Where "IMDb" stands before a rating in [line]; null when it doesn't. */
internal fun badgeIn(line: String): IntRange? = Regex("""IMDb(?= \d)""").find(line)?.range

/** A yellow plate with dark letters, a little taller than the capitals beside it. */
private class ImdbBadge : ReplacementSpan() {
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5C518.toInt() }

    private fun letters(beside: Paint) = Paint(beside).apply { textSize = beside.textSize * .76f; letterSpacing = -.02f; isFakeBoldText = true; color = SearchLook.INK }

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) paint.getFontMetricsInt(fm)
        return (letters(paint).measureText(text, start, end) + paint.textSize * (2 * SIDE + AFTER)).roundToInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val size = paint.textSize
        val letters = letters(paint)
        val middle = y - size * CAPITALS / 2
        val half = size * .52f
        val right = x + letters.measureText(text, start, end) + 2 * SIDE * size
        canvas.drawRoundRect(x, middle - half, right, middle + half, size * .2f, size * .2f, plate)
        canvas.drawText(text, start, end, x + SIDE * size, middle + letters.textSize * CAPITALS / 2, letters)
    }

    private companion object {
        const val CAPITALS = .727f // their height in Inter, of the size of the letters
        const val SIDE = .28f
        const val AFTER = .08f // with the space that follows
    }
}

// "" is a film MDBList has no Letterboxd score for, or a request that failed (asked again next start).
private val letterboxdCache = ConcurrentHashMap<String, String>()

/** What's known without the network: this session's answer, or null when it has to be asked. */
internal fun knownLetterboxd(imdbId: String): String? = letterboxdCache[imdbId]?.ifEmpty { null }

internal fun forgetLetterboxd() = letterboxdCache.clear()

/**
 * A film's Letterboxd score through MDBList, with the viewer's own API key (free, 1,000 requests a day). Answers are
 * kept on disk, so Home asks once per film; [fresh] (the title page) asks again to keep them current.
 */
internal fun letterboxd(imdbId: String, apiKey: String, fresh: Boolean = false): String? {
    if (!imdbId.startsWith("tt") || apiKey.isBlank()) return null
    if (!fresh) letterboxdCache[imdbId]?.let { return it.ifEmpty { null } }
    val url = "https://api.mdblist.com/imdb/movie/$imdbId?apikey=${android.net.Uri.encode(apiKey)}"
    val saved = Http.savedAnswer(url)
    val raw = if (saved != null && !fresh) saved else runCatching { Http.get(url, keep = true, timeoutMs = 5_000) }
        .onFailure { android.util.Log.w("Alder", "Letterboxd rating for $imdbId failed: ${it.javaClass.simpleName}") }
        .getOrNull() ?: saved
    val score = raw?.let { runCatching { parseLetterboxd(JSONObject(it)) }.getOrNull() }
    letterboxdCache[imdbId] = score.orEmpty()
    return score
}
