package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class SceneArtTest {
    private fun rgb(color: Int) = listOf(color ushr 16 and 255, color ushr 8 and 255, color and 255)

    private fun contrastWithWhite(color: Int): Double {
        val (r, g, b) = rgb(color).map { val c = it / 255.0; if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) }
        return 1.05 / (0.2126 * r + 0.7152 * g + 0.0722 * b + 0.05)
    }

    @Test fun whiteTextReadsOnEveryPicture() {
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            val picture = intArrayOf((0xFF shl 24) or (r shl 16) or (g shl 8) or b)
            assertTrue("$r $g $b", contrastWithWhite(sceneColor(picture)) > 12)
            // On a title's page the art shines through that colour.
            val (page, art) = rgb(sceneColor(picture)) to rgb(picture[0])
            val mixed = page.zip(art) { p, a -> (p + (a - p) * SceneArt.SHINE_THROUGH).toInt() }
            assertTrue("$r $g $b", contrastWithWhite((mixed[0] shl 16) or (mixed[1] shl 8) or mixed[2]) > 7)
        }
    }

    @Test fun wordsReadOnEveryEpisodeCard() {
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            val picture = intArrayOf((0xFF shl 24) or (r shl 16) or (g shl 8) or b)
            assertTrue("$r $g $b", contrastWithWhite(sceneColor(picture, most = .58f, lightness = .21f, browns = .07f)) > 7)
        }
        for (episode in 1..200) assertTrue("$episode", contrastWithWhite(hsl(ownHue(1, episode), .5f, .21f)) > 7)
    }

    @Test fun skinAndWoodGiveWayToAnotherColour() {
        val skin = 0xFFC08050.toInt(); val teal = 0xFF206870.toInt()
        val picture = intArrayOf(skin, skin, skin, teal)
        val (r, _, b) = rgb(sceneColor(picture)); assertTrue(r > b)
        val (r2, _, b2) = rgb(sceneColor(picture, browns = .07f)); assertTrue(b2 > r2)
    }

    @Test fun keepsThePicturesHue() {
        val (r, g, b) = rgb(sceneColor(intArrayOf(0xFF2060C0.toInt())))
        assertTrue(b > g && g > r)
        val (r2, g2, b2) = rgb(sceneColor(intArrayOf(0xFFE0A030.toInt())))
        assertTrue(r2 > g2 && g2 > b2)
    }

    @Test fun takesTheMainHueInsteadOfAMuddyAverage() {
        val blue = 0xFF1040D0.toInt(); val orange = 0xFFD08010.toInt()
        val (r, _, b) = rgb(sceneColor(intArrayOf(blue, blue, blue, orange)))
        assertTrue(b > r * 2)
    }

    @Test fun aBlackAndWhitePictureGivesDarkGrey() {
        val (r, g, b) = rgb(sceneColor(intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF808080.toInt())))
        assertEquals(r, g); assertEquals(g, b)
        assertTrue(r in 20..40)
    }
}
