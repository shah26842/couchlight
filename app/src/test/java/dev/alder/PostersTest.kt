package dev.alder

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** A title's poster is looked for, not believed in; and looking never holds the results up. */
class PostersTest {
    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/") { call ->
            val head = call.requestMethod == "HEAD"
            val code = when (call.requestURI.path) {
                "/there" -> 200
                "/only-get" -> if (head) 404 else 200
                "/broken" -> 500
                "/slow" -> { Thread.sleep(4_000); 404 }
                else -> 404
            }
            call.sendResponseHeaders(code, if (head) -1 else 1)
            if (!head) call.responseBody.use { it.write(1) }
            call.close()
        }
        start()
    }

    @After fun stop() { server.stop(0); threads.shutdownNow() }

    private fun title(poster: String?) = Meta(JSONObject().put("id", "a").put("type", "movie").put("name", "A").putOpt("poster", poster))
    private fun at(path: String) = title("http://127.0.0.1:${server.address.port}/$path")

    @Test fun onlyAPosterThatIsMissingCountsAsMissing() {
        val titles = listOf("there", "only-get", "broken", "missing").map(::at)
        assertTrue(titles.all(Posters::has)) // nobody has looked yet
        Posters.check(titles)
        assertTrue(titles.take(3).all(Posters::has))
        assertFalse(Posters.has(titles.last()))
        assertFalse(Posters.has(title(null)))
    }

    @Test fun aSlowServerHoldsNothingUp() {
        val began = System.nanoTime()
        Posters.check(listOf(at("slow"), at("gone")))
        assertTrue((System.nanoTime() - began) / 1_000_000 < 3_000)
        assertTrue(Posters.has(at("slow")))
        assertFalse(Posters.has(at("gone")))
    }
}
