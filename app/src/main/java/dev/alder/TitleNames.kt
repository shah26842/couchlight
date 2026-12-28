package dev.alder

import java.text.Normalizer

/** A title whose name holds what was typed: the letters typed are [from] until [end] of its name. */
internal class NameMatch<T>(val item: T, val name: String, val from: Int, val end: Int, val late: Boolean) {
    /** What's left of the name to type. After a space, the next word itself. */
    fun rest(typed: String): String = name.substring(end).let { if (typed.endsWith(' ')) it.trimStart { c -> !c.isLetterOrDigit() } else it }
}

/** A letter without its accent, in lower case. One letter stays one letter, so places in the name stay the same. */
private fun plain(c: Char): Char =
    (if (c.code < 128) c else Normalizer.normalize(c.toString(), Normalizer.Form.NFD).first()).lowercaseChar()

private fun isMark(c: Char) = !c.isLetterOrDigit() && c != ' '

/** Where [typed] ends in [name], read from [from]; marks such as ":" and "-" needn't be typed. -1: it isn't there. */
private fun reach(name: String, typed: String, from: Int): Int {
    var at = from
    for (c in typed) {
        if (c == ' ') { // a space stands for whatever is between two words: "spider man" is Spider-Man
            val word = at
            while (at < name.length && !name[at].isLetterOrDigit()) at++
            if (at == word && name.getOrNull(at - 1)?.isLetterOrDigit() != false) return -1 // unless a mark brought us here: "fast & f"
            continue
        }
        if (isMark(c) && name.getOrNull(at) != c) continue // the space before it went past it, or this name does without
        while (at < name.length && plain(name[at]) != c && isMark(name[at])) at++
        if (at >= name.length || plain(name[at]) != c) return -1
        at++
    }
    return at
}

private val article = Regex("^(the|a|an) ", RegexOption.IGNORE_CASE)

/**
 * The [items] whose name has what was [typed], likeliest first: the whole name, then names that start with it (a leading
 * "The" needn't be typed), then names with a later word that does. Within each, [items] keep their order, best known
 * first. So a whole name with two better known longer ones before it comes after those: "sever" is Severance, not "Sever".
 * When some are [famous], one of those before it is enough, and a whole name that isn't famous itself never leads.
 */
internal fun <T> predictTitles(typed: String, items: List<T>, famous: (T) -> Boolean = { true }, name: (T) -> String): List<NameMatch<T>> {
    val wanted = typed.trim().map(::plain).joinToString("").replace(Regex("\\s+"), " ")
    if (wanted.none { it.isLetterOrDigit() }) return emptyList()
    val (later, first) = items.mapNotNull { item ->
        val words = name(item)
        val second = article.find(words)?.value?.length ?: 0
        val starts = listOf(0, second) + words.indices.filter { it > 0 && words[it].isLetterOrDigit() && !words[it - 1].isLetterOrDigit() && words[it - 1] !in "'’" }
        starts.distinct().firstNotNullOfOrNull { from ->
            reach(words, wanted, from).takeIf { it >= 0 }?.let { NameMatch(item, words, from, it, late = from > second) }
        }
    }.partition { it.late }
    val (longer, whole) = first.partition { it.end < it.name.length }
    val known = longer.filter { famous(it.item) }.take(2)
    val ahead = known.ifEmpty { longer.take(2) }
    val before = if (ahead.size < 2) whole else first.subList(0, first.indexOf(ahead[1])) - longer.toSet()
    val leads = if (known.isEmpty()) before else before.filter { famous(it.item) }
    return leads + ahead + (whole - leads.toSet()) + (longer - ahead.toSet()) + later
}

/** The letters that go on to one of the names found, for the keyboard to light up; ' ' when a word ends there. */
internal fun nextLetters(typed: String, matches: List<NameMatch<*>>): Set<Char> = matches.mapNotNull { match ->
    match.rest(typed).trimStart { isMark(it) }.firstOrNull()?.let(::plain)
}.toSet()

/** Movies and shows in turn, each kind in its own order: two lists that are each best first make one. */
internal fun inTurn(titles: List<Meta>): List<Meta> {
    val kinds = titles.groupBy { it.type }.values.toList()
    return (0 until (kinds.maxOfOrNull { it.size } ?: 0)).flatMap { i -> kinds.mapNotNull { it.getOrNull(i) } }
}

/**
 * What a search shows: movies and shows apart, best first. The kind with the best match leads, by its [fame]: for "sever"
 * the show Severance, not the film. A kind without titles is left out. For a description, the titles that fit it
 * ([described]) lead. Add-ons add theirs behind them, never a row of their own, and not the ones that only share a word
 * with it ("Something Like Summer" for "something like Dune"). Once a title carries the name, it was a name after all,
 * and it leads. Titles without a poster come last.
 */
internal fun searchRows(
    query: String, answers: List<Meta>, described: List<Meta>, perType: Int = 20, fame: (Meta) -> Double = WellKnown::fame, hasPoster: (Meta) -> Boolean = Posters::has,
): List<Pair<String, List<Meta>>> {
    val found = withoutTwins(answers)
    // The names as the predictions have them, so the results start with the title that Type showed first.
    val named = predictTitles(query, bestKnownFirst(inTurn(found), fame), { isFamous(fame(it)) }) { it.name }.filterNot { it.late }.map { it.item }
    val ranked = (named + rankSearchTitles(found, query, rating = { it.rating?.toDoubleOrNull() }) { it.name }).distinctBy { it.type to it.id }
    val titles = when {
        described.isEmpty() -> ranked
        carriesName(query, found) -> ranked + described
        else -> described + ranked.filter { t -> described.any { it.type == t.type } && !sharesWord(query, t.name) }
    }.distinctBy { it.type to it.id }.let { postersFirst(query, it, hasPoster) }
    val first = titles.firstOrNull()?.type
    return listOf("movie", "series").sortedBy { if (it == first) 0 else 1 }
        .map { type -> type to titles.filter { it.type == type }.take(perType) }
        .filter { it.second.isNotEmpty() }
}

/** The ones with a poster first, otherwise in their order. The only title with exactly the name asked for stays where it is. */
private fun postersFirst(query: String, titles: List<Meta>, hasPoster: (Meta) -> Boolean): List<Meta> {
    val words = searchWords(query)
    fun asked(t: Meta) = if (words.isEmpty()) t.name.equals(query.trim(), ignoreCase = true) else searchWords(t.name) == words
    val only = titles.filter(::asked).singleOrNull()
    val (first, last) = titles.partition { hasPoster(it) || it === only }
    return first + last
}

private fun sharesWord(query: String, title: String) = searchWords(query).filter { it.length > 2 }.toSet().let { words -> searchWords(title).any { it in words } }

/**
 * What was [found], and behind it what a search for [anime] brought. That one always answers with something: once a title
 * carries the name, only the anime that carry it too are meant.
 */
internal fun withAnime(query: String, found: List<Meta>, anime: List<Meta>): List<Meta> =
    found + if (carriesName(query, found)) anime.filter { carriesName(query, listOf(it)) } else anime

/** Whether [query] is the name, or the start of the name, of a title that was found. */
internal fun carriesName(query: String, found: List<Meta>) =
    found.any { namesTitle(query, it.name) } || predictTitles(query, found) { it.name }.isNotEmpty()
