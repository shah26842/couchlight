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
}
