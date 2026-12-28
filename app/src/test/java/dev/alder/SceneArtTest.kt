package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    /** The round buttons of a title's page have the hue of its picture, and their names and icons can be read. */
    @Test fun buttonsKeepTheHueOfThePicture() {
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            val dark = sceneColor(intArrayOf((0xFF shl 24) or (r shl 16) or (g shl 8) or b))
            assertTrue("$r $g $b", contrastWithWhite(lighter(dark, .25f)) > 6)
        }
        val (r, g, b) = rgb(lighter(sceneColor(intArrayOf(0xFF206870.toInt())), .25f)); assertTrue(b > r && g > r)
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

    @Test fun onlyLogosWithoutBrightPartsTurnWhite() {
        val black = 0xFF050505.toInt(); val red = 0xFFB01020.toInt(); val gold = 0xFFE0A030.toInt(); val clear = 0
        assertTrue(isDarkLogo(intArrayOf(black, black, clear, clear)))
        assertTrue(isDarkLogo(intArrayOf(0xFF101840.toInt(), black)))
        assertTrue(!isDarkLogo(intArrayOf(red, red, clear)))
        assertTrue(!isDarkLogo(IntArray(100) { if (it < 23) gold else black })) // Dune: a black disc in a ring of light
        assertTrue(!isDarkLogo(intArrayOf(clear, clear)))
        assertTrue(!isDarkLogo(intArrayOf()))
    }

    @Test fun aLogoLosesTheEmptySpaceAroundIt() {
        val ink = 0xFFFFFFFF.toInt(); val faint = 0x10FFFFFF; val none = 0
        val picture = intArrayOf(
            none, none, none, none, none,
            none, faint, ink, none, none,
            none, none, none, ink, none,
            none, none, none, none, none)
        assertEquals(listOf(2, 1, 4, 3), drawnPart(picture, 5)?.toList())
        assertEquals(listOf(0, 0, 3, 2), drawnPart(IntArray(6) { ink }, 3)?.toList())
        assertEquals(null, drawnPart(IntArray(6) { faint }, 3))
    }

    @Test fun largerPostersOnlyWhereTheyExist() {
        assertEquals("https://images.metahub.space/poster/medium/tt1/img", largerPoster("https://images.metahub.space/poster/small/tt1/img"))
        assertEquals("https://image.tmdb.org/t/p/w500/a.jpg", largerPoster("https://image.tmdb.org/t/p/w342/a.jpg"))
        assertEquals("https://example.com/poster/small/a.jpg", largerPoster("https://example.com/poster/small/a.jpg"))
        assertEquals(null, largerPoster(null))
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

    @Test fun aNameHasTheColourOfItsLogo() {
        fun logo(vararg parts: Pair<Int, Long>) = parts.flatMap { (count, color) -> List(count) { color.toInt() } }.toIntArray()
        fun redGreenBlue(color: Int) = Triple(color ushr 16 and 255, color ushr 8 and 255, color and 255)
        val (r, g, b) = redGreenBlue(logoColor(logo(300 to 0L, 60 to 0xFFE4002B, 100 to 0xFFFFFFFF))!!)
        assertTrue(r > 200 && r > 2 * g && r > b + 80) // red, though more of the logo is white
        val blue = logoColor(logo(50 to 0xFF1020A0))!!
        assertTrue(redGreenBlue(blue).let { (r, g, b) -> b > r && b > g } && luminance(blue) >= .22f) // light enough to read
        assertNull(logoColor(logo(300 to 0L, 100 to 0xFFFBF7F0)))
        assertNull(logoColor(logo(100 to 0xFFFFFFFF, 4 to 0xFFE4002B))) // one red dot doesn't make it red
        assertNull(logoColor(logo(300 to 0x00FF0000L)))
    }

    @Test fun aButtonFillsUpInAColourThatShowsOnWhiteAndUnderBlackWords() {
        fun contrast(a: Int, b: Int) = (maxOf(luminance(a), luminance(b)) + .05f) / (minOf(luminance(a), luminance(b)) + .05f)
        for (picture in listOf(0xFF1030C0, 0xFFE02020, 0xFFF0E040, 0xFF20A040, 0xFF808080, 0xFF050505, 0xFFFFFFFF).map { it.toInt() }) {
            val fill = fillColor(IntArray(100) { picture })
            val name = Integer.toHexString(picture) + " gives " + Integer.toHexString(fill)
            assertTrue(name, contrast(fill, Screen.TEXT) > 2.2f)
            assertTrue(name, contrast(fill, Screen.BASE) > 5.5f)
        }
        val blue = fillColor(IntArray(100) { 0xFF1030C0.toInt() })
        assertTrue("still blue", (blue and 255) > (blue ushr 16 and 255) + 40)
    }
}
