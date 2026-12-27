package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class OpenArtTest {
    /** A scene that goes on in every direction: soft shapes in their own colours, for each [seed] others. */
    private fun scene(seed: Int, x: Float, y: Float): Int {
        fun wave(k: Int) = (sin(x * (.21f + .05f * ((seed * 7 + k * 3) % 5)) + seed * 1.7f + k) * cos(y * (.19f + .04f * ((seed * 5 + k) % 6)) + seed + k * 2) + 1) / 2
        val lift = seed % 3
        fun level(k: Int) = (wave(k) * 150 + if (k == lift) 100 else 10).toInt().coerceIn(0, 255)
        return (255 shl 24) or (level(0) shl 16) or (level(1) shl 8) or level(2)
    }

    private fun poster(seed: Int) = IntArray(POSTER_W * POSTER_H) { scene(seed, it % POSTER_W + 10f, it / POSTER_W + 2f) }
    private fun wide(seed: Int, scale: Float = 1f, dx: Float = 0f) = IntArray(WIDE_W * WIDE_H) { scene(seed, (it % WIDE_W) / scale + dx, (it / WIDE_W) / scale) }

    @Test fun aPosterIsFoundInItsOwnPicture() {
        for (seed in 1..4) for (scale in listOf(.8f, 1f, 1.3f)) assertTrue("scene $seed at $scale", echo(poster(seed), wide(seed, scale, 3f)).same)
    }

    @Test fun anotherSceneInOtherColoursIsSomethingElse() {
        assertTrue(echo(poster(1), wide(2)).other)
        assertTrue(echo(poster(3), wide(1)).other)
    }

    private fun small(pictures: Map<String, IntArray>) = { url: String, _: Int, _: Int -> pictures[url] }
    private val pictures = mapOf("poster" to poster(1), "same" to wide(1), "again" to wide(1, 1.2f), "other" to wide(2), "main" to wide(3))

    @Test fun theMainPictureStaysUnlessItIsThePosterAgain() {
        assertEquals("main", besidePoster("main", "poster", listOf("other"), small(pictures)))
        assertEquals("other", besidePoster("same", "poster", listOf("again", "missing", "other"), small(pictures)))
        assertEquals("nothing better", "same", besidePoster("same", "poster", listOf("again"), small(pictures)))
        assertNull("can't be told without the poster", besidePoster("main", "gone", emptyList(), small(pictures)))
    }

    /** TMDB is only asked when the main picture won't do. */
    @Test fun otherPicturesAreOnlyLookedUpWhenNeeded() {
        val stills = object : AbstractList<String>() {
            override val size: Int get() = throw AssertionError("asked for")
            override fun get(index: Int): String = throw AssertionError("asked for")
        }
        assertEquals("main", besidePoster("main", "poster", stills, small(pictures)))
    }
}
