package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearArtTest {
    /** Light and dark stripes, 24 px each, whose edges take [soft] px from one to the other. */
    private fun stripes(width: Int, soft: Int, low: Int = 40, high: Int = 200) = detailOf(width, 400) { y, into ->
        for (x in into.indices) {
            val at = (x + y * 5) % 48
            val up = when { at < soft -> at / soft.toFloat(); at < 24 -> 1f; at < 24 + soft -> 1 - (at - 24) / soft.toFloat(); else -> 0f }
            val light = (low + (high - low) * up).toInt()
            into[x] = (255 shl 24) or (light shl 16) or (light shl 8) or light
        }
    }

    @Test fun sharpEdgesCountInFull() {
        assertEquals(1_920, stripes(1_920, 1))
        assertEquals(1_280, stripes(1_280, 1)) // a smaller one has less, however sharp
    }

    @Test fun aPictureMadeLargerIsSoft() {
        assertTrue(stripes(1_920, 2)!! >= SOFT)
        assertTrue(stripes(1_920, 10)!! < SOFT)
        assertTrue(stripes(1_920, 20)!! < stripes(1_920, 10)!!)
        assertTrue(stripes(1_280, 10)!! < stripes(1_920, 10)!!)
    }

    @Test fun aPictureWithoutEdgesTellsNothing() {
        assertNull(stripes(1_920, 5, low = 100, high = 130))
        assertNull(detailOf(1_920, 1_080) { _, into -> into.fill(0) })
    }

    @Test fun theFirstSharpOneTakesItsPlace() {
        val asked = ArrayList<String>()
        val has = mapOf("a" to 500, "b" to null, "c" to 900, "d" to 1_100)
        assertEquals("c", clearer(480, listOf("a", "b", "c", "d")) { asked += it; has[it] })
        assertEquals(listOf("a", "b", "c"), asked)
    }

    @Test fun elseTheBestIfItIsMuchBetter() {
        val has = mapOf("a" to 560, "b" to 690, "c" to 610)
        assertEquals("b", clearer(431, listOf("a", "b", "c"), has::get))
        assertNull(clearer(600, listOf("a", "b", "c"), has::get)) // hardly better: the title's own stays
        assertNull(clearer(700, listOf("x")) { 750 })
        assertNull(clearer(500, emptyList(), has::get))
    }

    @Test fun aPictureHasOneNameInEverySize() {
        assertEquals(artName("https://image.tmdb.org/t/p/original/abc.jpg"), artName("https://image.tmdb.org/t/p/w1280/abc.jpg"))
        assertEquals("/tt0118300/img", artName("https://images.metahub.space/background/medium/tt0118300/img"))
        assertEquals(artName("https://images.metahub.space/background/large/tt0118300/img"), artName("https://images.metahub.space/background/medium/tt0118300/img"))
        assertNull(artName("https://images.metahub.space/poster/small/tt0118300/img")) // posters stay as they are
        assertNull(artName("https://example.com/x/y.jpg"))
    }

    @Test fun aPictureNobodyLookedAtStays() {
        val url = "https://images.metahub.space/background/large/tt0000001/img"
        assertEquals(url, ClearArt.of(url))
        assertEquals(listOf(url), ClearArt.sharpOf(listOf(url)))
    }
}
