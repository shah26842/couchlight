package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageSizeTest {
    private val original = "https://image.tmdb.org/t/p/original/abc.jpg"

    @Test
    fun fullScreenArtNeverAsksForTheOriginal() {
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", sizedImageUrl(original, 1920))
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", sizedImageUrl(original, 3840))
    }

    @Test
    fun cardsAskForTheSmallCopy() {
        assertEquals("https://image.tmdb.org/t/p/w780/abc.jpg", sizedImageUrl(original, 496))
    }

    @Test
    fun metahubAsksForTheLargeCopy() {
        assertEquals("https://images.metahub.space/background/large/tt1/img",
            sizedImageUrl("https://images.metahub.space/background/medium/tt1/img", 1920))
    }

    /** To look for faces in, or to show out of focus: MetaHub's medium background is as big as its large one. */
    @Test
    fun aTinyPictureComesFromTheSmallestCopy() {
        assertEquals("https://images.metahub.space/background/small/tt1/img", sizedImageUrl("https://images.metahub.space/background/medium/tt1/img", 120))
        assertEquals("https://images.metahub.space/poster/small/tt1/img", smallImageUrl("https://images.metahub.space/poster/large/tt1/img"))
        assertEquals("https://image.tmdb.org/t/p/w342/abc.jpg", smallImageUrl(original))
        assertEquals("https://example.com/a.jpg", smallImageUrl("https://example.com/a.jpg"))
    }

    /** A picture is known by its smallest copy: another page's one can stand in for it, but never another picture. */
    @Test
    fun aCopyInAnotherSizeIsTheSamePicture() {
        val hub = "https://images.metahub.space/background/"
        val sizes = listOf(original, original.replace("original", "w1280"), original.replace("original", "w780")).map(::smallImageUrl)
        assertEquals(1, sizes.distinct().size)
        assertEquals(smallImageUrl("${hub}medium/tt0110912/img"), smallImageUrl("${hub}large/tt0110912/img"))
        val others = listOf("${hub}medium/tt0110912/img", "${hub}medium/tt0903747/img", "https://images.metahub.space/poster/medium/tt0110912/img")
        assertEquals(3, others.map(::smallImageUrl).distinct().size)
    }

    /** A card asks for the small copy, which is as wide as it is; a larger poster and the art behind a page get the large one. */
    @Test
    fun aCardNeedsNoLargePoster() {
        val poster = "https://images.metahub.space/poster/medium/tt1/img"
        assertEquals(smallImageUrl(poster), sizedImageUrl(poster, 276))
        assertEquals("https://images.metahub.space/poster/large/tt1/img", sizedImageUrl(poster, 420))
    }

    @Test
    fun aCopyServesAnotherPageWhenItIsSharpEnough() {
        assertEquals(true, serves(276, 256))
        assertEquals(false, serves(276, 480)) // too small: it only stands in
        assertEquals(false, serves(1280, 256)) // far too large
        assertEquals(true, serves(1280, 1920)) // there's no larger one
    }
}
