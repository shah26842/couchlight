package dev.alder

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class QuietTest {
    @After fun end() = Quiet.end()

    @Test fun workWaitsForTheEndOfTheVideo() {
        val done = CountDownLatch(1)
        Quiet.begin()
        thread { Quiet.rest(); done.countDown() }
        assertFalse(done.await(200, TimeUnit.MILLISECONDS))
        Quiet.end()
        assertTrue(done.await(5, TimeUnit.SECONDS))
    }

    @Test(timeout = 5_000) fun nothingWaitsWithoutAVideo() = Quiet.rest()
}
