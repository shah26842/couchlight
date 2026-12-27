package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastTest {

    @Test
    fun parseCastMemberValid() {
        val member = parseCastMember("  Cillian Murphy  ", "  J. Robert Oppenheimer  ", " https://img.org/cillian.jpg ")
        assertEquals("Cillian Murphy", member?.name)
        assertEquals("J. Robert Oppenheimer", member?.character)
        assertEquals("https://img.org/cillian.jpg", member?.photo)
        assertEquals("CM", member?.initials)
        assertFalse(member?.isDirector == true)
    }

    @Test
    fun parseCastMemberDirector() {
        val dir = CastMember("Christopher Nolan", character = "Director", role = "director", tmdbId = 525)
        assertEquals("Christopher Nolan", dir.name)
        assertEquals("Director", dir.character)
        assertTrue(dir.isDirector)
        assertEquals("CN", dir.initials)
        assertEquals(525, dir.tmdbId)
    }

    @Test
    fun parseCastMemberBlanks() {
        assertNull(parseCastMember("   "))
        assertNull(parseCastMember(null))

        val noRole = parseCastMember("Emily Blunt", "   ", "")
        assertEquals("Emily Blunt", noRole?.name)
        assertNull(noRole?.character)
        assertNull(noRole?.photo)
    }

    @Test
    fun initialsGeneration() {
        assertEquals("CM", CastMember("Cillian Murphy").initials)
        assertEquals("Z", CastMember("Zendaya").initials)
        assertEquals("RD", CastMember("Robert Downey Jr.").initials)
        assertEquals("RD", CastMember("Robert Downey Jr").initials)
        assertEquals("AC", CastMember("A B C").initials)
        assertEquals("", CastMember("").initials)
    }

    @Test
    fun tmdbInvalidId() {
        assertEquals(emptyList<CastMember>(), Tmdb.cast("invalid_id", "movie"))
        assertEquals(emptyList<CastMember>(), Tmdb.cast("", "series"))
        assertEquals(emptySet<String>(), Tmdb.personCredits(null, "", false))
        assertEquals(emptyList<Meta>(), Tmdb.similar("invalid_id", "movie"))
        assertEquals(emptyList<Meta>(), Tmdb.similar("", "series"))
    }

    /** The director is on the first screen of the story page, right after the leads. */
    @Test
    fun peopleComeLeadsFirstThenTheDirector() {
        val actors = (1..9).map { CastMember("Actor $it", character = "Role $it") }
        val directors = (1..3).map { CastMember("Director $it", role = "director") }
        assertEquals(listOf("Actor 1", "Actor 2", "Actor 3", "Actor 4", "Actor 5", "Director 1", "Director 2", "Actor 6", "Actor 7", "Actor 8", "Actor 9"),
            peopleInOrder(directors + actors).map { it.name })
        assertEquals(listOf("Actor 1", "Director 1"), peopleInOrder(listOf(directors[0], actors[0])).map { it.name })
        assertEquals(emptyList<CastMember>(), peopleInOrder(emptyList()))
        assertEquals(40, peopleInOrder((1..200).map { CastMember("Actor $it") }).size)
    }
}
