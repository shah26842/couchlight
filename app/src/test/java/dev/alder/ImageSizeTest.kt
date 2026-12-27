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
}
