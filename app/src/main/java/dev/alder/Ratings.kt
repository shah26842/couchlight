package dev.alder

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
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

private val outOfTen = Regex("""^(\d{1,2}(?:[.,]\d+)?)(?:\s*/\s*10)?$""")

/** The number in an add-on's rating, "8.1". Null when it only says that there is none: "NA", "N/A", "0" or "-". */
internal fun ratingIn(text: String?): String? =
    text?.trim()?.let(outOfTen::find)?.groupValues?.get(1)?.replace(',', '.')?.takeIf { it.toDouble() > 0 && it.toDouble() <= 10 }

/** The ratings to show, in order, for Settings → Ratings ("imdb", "letterboxd", "both"); IMDb stands in for a missing Letterboxd. */
internal fun shownRatings(pick: String, imdb: String?, letterboxd: String?): List<Pair<String, String>> {
    val i = ratingIn(imdb)?.let { "IMDb" to it }
    val l = letterboxd?.let { LETTERBOXD to it }
    return when (pick) {
        "letterboxd" -> listOfNotNull(l ?: i)
        "both" -> listOfNotNull(i, l)
        else -> listOfNotNull(i)
    }
}

/** [line] with a tag around the name before each rating, as Classic has it ([Screen.ratingTag]). Read aloud, it's still the name. */
internal fun withTags(line: String): CharSequence {
    val tags = tagsIn(line).ifEmpty { return line }
    return SpannableString(line).apply { for (at in tags) setSpan(RatingTag(), at.first, at.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
}

/** Where the names of ratings stand in [line], each before its number. */
internal fun tagsIn(line: String): List<IntRange> = Regex("""(IMDb|$LETTERBOXD)(?= \d)""").findAll(line).map { it.range }.toList()

/** [line] with a star where it says IMDb before a rating; Letterboxd's, which is out of 5, keeps its name. Read aloud, it's still the name. */
internal fun withStars(line: String, screen: Screen, size: Float = .82f): CharSequence {
    val at = tagsIn(line).filter { line.startsWith("IMDb", it.first) }.ifEmpty { return line }
    val star = screen.getDrawable(R.drawable.ic_star)?.mutate()?.apply { setTint(SearchLook.WARM) } ?: return line
    return SpannableString(line).apply { for (r in at) setSpan(RatingStar(star, size), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
}

/** In line with the middle of the numbers beside it, whose [size] it has a part of. */
private class RatingStar(private val star: Drawable, private val size: Float) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) paint.getFontMetricsInt(fm)
        return (paint.textSize * size).roundToInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val side = (paint.textSize * size).roundToInt()
        val head = (y - paint.textSize * RatingTag.CAPITALS / 2 - side / 2f).roundToInt()
        star.setBounds(x.roundToInt(), head, x.roundToInt() + side, head + side)
        star.draw(canvas)
    }
}

/** Warm letters in a thin warm frame, a little taller than the words beside it. */
private class RatingTag : ReplacementSpan() {
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Screen.GLASS }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Screen.TUNGSTEN_RIM; style = Paint.Style.STROKE }

    private fun letters(beside: Paint) = Paint(beside).apply { textSize = beside.textSize * LETTERS; letterSpacing = 0f; isFakeBoldText = true; color = Screen.TUNGSTEN }

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) paint.getFontMetricsInt(fm)
        return (letters(paint).measureText(text, start, end) + paint.textSize * (2 * SIDE + AFTER)).roundToInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val size = paint.textSize
        val letters = letters(paint)
        val middle = y - size * CAPITALS / 2
        rim.strokeWidth = size / 14
        val inset = rim.strokeWidth / 2 // the frame stays inside
        val box = RectF(x + inset, middle - size * HALF + inset, x + letters.measureText(text, start, end) + 2 * SIDE * size - inset, middle + size * HALF - inset)
        for (part in listOf(glass, rim)) canvas.drawRoundRect(box, size * .2f, size * .2f, part)
        canvas.drawText(text, start, end, x + SIDE * size, middle + letters.textSize * CAPITALS / 2, letters)
    }

    companion object {
        const val CAPITALS = .727f // their height in Inter, of the size of the letters
        const val LETTERS = .82f
        const val HALF = .56f // of its height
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

internal const val GENRES = 3 // on a title's page, and wherever there's room for them

/** Writes a line of facts with as many genres as fit into [room], up to [most]: [line] makes it with so many. */
internal fun android.widget.TextView.fitGenres(room: Int, most: Int = GENRES, line: (Int) -> CharSequence) {
    for (genres in most downTo 0) {
        text = line(genres)
        if (android.text.Layout.getDesiredWidth(text, paint) <= room) return
    }
}
