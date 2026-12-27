package dev.alder

import org.junit.Assert.*
import org.junit.Test

class SeekerTest {
    @Test fun setsOutFromTheLeftAndLightsWhatItPasses() {
        val light = Seeker()
        light.move(start = true)
        assertEquals(0f, light.at, .001f)
        assertEquals(1f, light.on(0f), .001f)
        assertTrue(light.on(.5f) < .01f)
        Thread.sleep(500)
        light.move(start = false)
        assertTrue(light.at in .15f..1f)
        assertEquals(1f, light.on(light.at), .001f)
        assertTrue("the tail is behind it", light.on(light.at - .08f) > light.on(light.at + .08f))
    }
}
