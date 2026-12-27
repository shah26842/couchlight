package dev.alder

import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Which titles really have a poster: a catalog gives every title an address for one, but behind many there's no picture. */
internal object Posters {
    private val there = ConcurrentHashMap<String, Boolean>()
    private val pool = Executors.newFixedThreadPool(8)

    /** False for a title without a poster, once [check] has looked; until then its address counts. */
    fun has(meta: Meta): Boolean = meta.poster?.let { there[it] != false } == true

    /** Looks whether the posters of [titles] are there, for a moment at most: a slow server doesn't hold them up. Blocks. */
    fun check(titles: List<Meta>) {
        val asked = titles.mapNotNull { it.poster }.distinct().filter { !there.containsKey(it) && "image.tmdb.org" !in it } // TMDB only names pictures it has
        runCatching {
            pool.invokeAll(asked.map { url -> Callable { Http.exists(url)?.let { there[url] = it } } }, LONGEST_MS, TimeUnit.MILLISECONDS)
        }
    }

    private const val LONGEST_MS = 1_200L
}
