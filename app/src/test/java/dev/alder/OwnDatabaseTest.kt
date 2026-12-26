package dev.alder

import android.content.SharedPreferences
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class OwnDatabaseTest {
    private val token = "ab".repeat(32)
    private val requests = CopyOnWriteArrayList<String>()
    private var answer = 200 to "{}"
    private lateinit var server: HttpServer
    private val realHost = OwnDatabase.host

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests += exchange.requestBody.readBytes().decodeToString()
            val (code, body) = answer
            exchange.sendResponseHeaders(code, body.length.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()
        OwnDatabase.host = "http://127.0.0.1:${server.address.port}"
        OwnDatabase.init(TestPrefs())
    }

    @After
    fun stop() {
        server.stop(0)
        OwnDatabase.host = realHost
        OwnDatabase.init(null as SharedPreferences?)
    }

    private fun tokenItem(value: String = token) =
        Library.newItem(OwnDatabase.TOKEN_ID, "other", "Couchlight database", null).apply { state.put("video_id", value) }

    private fun film(id: String = "tt1", modified: String = "2026-01-01T00:00:00.000Z") =
        Library.newItem(id, "movie", "A Film", null).apply { put("_mtime", modified); state.put("timesWatched", 2) }

    @Test
    fun sendsNothingForAnAccountWithoutTheToken() {
        OwnDatabase.learn("someone", listOf(film(), tokenItem("not a token")))
        OwnDatabase.save("someone", listOf(film()))
        OwnDatabase.queue("someone", listOf(film()))
        OwnDatabase.send("someone")
        assertFalse(OwnDatabase.isOn("someone"))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun oneAccountsTokenIsNotUsedForAnother() {
        OwnDatabase.learn("mine", listOf(tokenItem()))
        OwnDatabase.learn("theirs", listOf(film()))
        assertTrue(OwnDatabase.isOn("mine"))
        assertFalse(OwnDatabase.isOn("theirs"))
    }

    @Test
    fun writesTitlesAndMarksAndLeavesOutTheToken() {
        OwnDatabase.learn("mine", listOf(tokenItem()))
        val mark = Library.newItem(Library.notForMeId("series", "tt2"), "other", "A Show", null).also { Library.setNotForMe(it, true) }
        OwnDatabase.queue("mine", listOf(film(), mark, tokenItem()))
        OwnDatabase.send("mine")
        val writes = JSONObject(requests.single()).getJSONArray("writes").objects().map { it.getJSONObject("update") }
            .associate { it.getString("name").substringAfter("/stats/$token/") to it.getJSONObject("fields") }
        assertEquals(setOf("titles/tt1", "marks/tt2"), writes.keys)
        assertEquals("2", writes.getValue("titles/tt1").getJSONObject("timesWatched").getString("integerValue"))
        assertEquals("tt1", JSONObject(writes.getValue("titles/tt1").getJSONObject("item").getString("stringValue")).getString("_id"))
        assertEquals("disliked", writes.getValue("marks/tt2").getJSONObject("mark").getString("stringValue"))
        assertEquals("series", writes.getValue("marks/tt2").getJSONObject("type").getString("stringValue"))
        assertEquals(0, OwnDatabase.waiting("mine"))
    }

    @Test
    fun aRefusedSaveWaitsAndTheNewestOneIsSentLater() {
        OwnDatabase.learn("mine", listOf(tokenItem()))
        answer = 403 to """{"error":{"code":403}}"""
        OwnDatabase.queue("mine", listOf(film(modified = "2026-01-02T00:00:00.000Z")))
        assertTrue(runCatching { OwnDatabase.send("mine") }.isFailure)
        assertEquals(1, OwnDatabase.waiting("mine"))
        OwnDatabase.queue("mine", listOf(film(modified = "2026-01-01T00:00:00.000Z")))
        answer = 200 to "{}"
        OwnDatabase.send("mine")
        assertTrue("2026-01-02" in requests.last())
        assertEquals(0, OwnDatabase.waiting("mine"))
    }

    @Test
    fun forgetsTheTokenOnceTheAccountHasNone() {
        OwnDatabase.learn("mine", listOf(tokenItem()))
        OwnDatabase.queue("mine", listOf(film()))
        OwnDatabase.learn("mine", listOf(film()))
        assertFalse(OwnDatabase.isOn("mine"))
        assertEquals(0, OwnDatabase.waiting("mine"))
    }

    @Test
    fun documentIdsHaveNoSlashes() {
        assertEquals("kitsu:12~a%2Fb%20c%2A", OwnDatabase.documentId("kitsu:12~a/b c*"))
        assertNull(OwnDatabase.document(tokenItem()))
    }
}
