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

/** A session as Firebase makes it: its middle part says {"aud":"their-project"}. */
private const val ID_1 = "head.eyJhdWQiOiJ0aGVpci1wcm9qZWN0In0.sign"

class OwnDatabaseTest {
    private class Request(val path: String, val body: String, val signedAs: String?)

    private val requests = CopyOnWriteArrayList<Request>()
    private var commit = 200 to "{}"
    private var signIn = 200 to """{"idToken":"$ID_1","refreshToken":"refresh-1","expiresIn":"3600","localId":"me"}"""
    private var renew = 200 to """{"id_token":"id-2","refresh_token":"refresh-2","expires_in":"3600"}"""
    private var titles = "{}"
    private lateinit var server: HttpServer
    private val realHosts = OwnDatabase.hosts
    private val store = TestPrefs()

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests += Request(path, exchange.requestBody.readBytes().decodeToString(), exchange.requestHeaders.getFirst("Authorization"))
            val (code, body) = when {
                path.contains("accounts:") -> signIn
                path == "/v1/token" -> renew
                path.endsWith(":commit") -> commit
                path.endsWith("/titles") -> 200 to titles
                else -> 200 to "{}"
            }
            exchange.sendResponseHeaders(code, body.length.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()
        val at = "http://127.0.0.1:${server.address.port}"
        OwnDatabase.hosts = OwnDatabase.Hosts(at, at, at)
        OwnDatabase.init(store)
    }

    @After
    fun stop() {
        server.stop(0)
        OwnDatabase.hosts = realHosts
        OwnDatabase.init(null as SharedPreferences?)
    }

    private fun film(id: String = "tt1", modified: String = "2026-01-01T00:00:00.000Z") =
        Library.newItem(id, "movie", "A Film", null).apply { put("_mtime", modified); state.put("timesWatched", 2) }

    private fun commits() = requests.filter { it.path.endsWith(":commit") }
    private fun written(request: Request) = JSONObject(request.body).getJSONArray("writes").objects().map { it.getJSONObject("update") }
        .associate { it.getString("name").substringAfter("/users/me/") to it.getJSONObject("fields") }

    @Test
    fun sendsNothingUntilSomeoneSignsIn() {
        OwnDatabase.learn("someone", listOf(film()))
        OwnDatabase.save("someone", listOf(film()))
        OwnDatabase.send("someone")
        assertFalse(OwnDatabase.isOn("someone"))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun oneProfilesSignInIsNotUsedForAnother() {
        OwnDatabase.signIn("mine", "me@example.com", "secret", "public")
        assertTrue(OwnDatabase.isOn("mine"))
        assertFalse(OwnDatabase.isOn("theirs"))
    }

    @Test
    fun keepsTheSessionButNeverThePassword() {
        OwnDatabase.signIn("mine", "me@example.com", "my secret", "public")
        assertFalse(store.all.values.any { "my secret" in it.toString() })
        assertFalse(store.all.keys.any { "mine" in it })
    }

    @Test
    fun writesTitlesAndMarksAsTheSignedInUser() {
        OwnDatabase.signIn("mine", "me@example.com", "secret", "public")
        val mark = Library.newItem(Library.notForMeId("series", "tt2"), "other", "A Show", null).also { Library.setMark(it, true) }
        val like = Library.newItem(Library.likedId("movie", "tt3"), "other", "A Film", null).also { Library.setMark(it, true) }
        val hidden = Library.hiddenItem("series", "tt4", JSONObject().put("name", "A Show").put("timeOffset", 5L), true)
        OwnDatabase.queue("mine", listOf(film(), mark, like, hidden))
        OwnDatabase.send("mine")
        val request = commits().single()
        assertEquals("Bearer $ID_1", request.signedAs)
        val writes = written(request)
        assertEquals(setOf("titles/tt1", "marks/tt2", "marks/tt3", "hidden/tt4"), writes.keys)
        assertTrue(writes.getValue("hidden/tt4").getJSONObject("hidden").getBoolean("booleanValue"))
        assertEquals("2", writes.getValue("titles/tt1").getJSONObject("timesWatched").getString("integerValue"))
        assertEquals("tt1", JSONObject(writes.getValue("titles/tt1").getJSONObject("item").getString("stringValue")).getString("_id"))
        assertEquals("liked", writes.getValue("marks/tt3").getJSONObject("mark").getString("stringValue"))
        assertEquals("disliked", writes.getValue("marks/tt2").getJSONObject("mark").getString("stringValue"))
        assertEquals("series", writes.getValue("marks/tt2").getJSONObject("type").getString("stringValue"))
        assertEquals(0, OwnDatabase.waiting("mine"))
    }

    @Test
    fun syncSendsOnlyWhatTheDatabaseLacksOrHasOlder() {
        titles = """{"documents":[
            {"name":"x/users/me/titles/tt1","fields":{"modified":{"stringValue":"2026-01-01T00:00:00.000Z"}}},
            {"name":"x/users/me/titles/tt2","fields":{"modified":{"stringValue":"2026-01-01T00:00:00.000Z"}}}]}"""
        OwnDatabase.signIn("mine", "me@example.com", "secret", "public")
        // The hearts' server isn't part of this test: asked just now.
        val account = store.all.keys.first { it.startsWith("session/") }.removePrefix("session/")
        store.edit().putString("likesAt/$account", System.currentTimeMillis().toString()).apply()
        val library = listOf(film("tt1"), film("tt2", "2026-02-01T00:00:00.000Z"), film("tt3"))
        OwnDatabase.sync("mine", library)
        assertEquals(setOf("titles/tt2", "titles/tt3"), written(commits().single()).keys)
        OwnDatabase.sync("mine", library)
        assertEquals(1, commits().size)
    }

    @Test
    fun aRefusedSaveWaitsAndTheNewestOneIsSentLater() {
        OwnDatabase.signIn("mine", "me@example.com", "secret", "public")
        commit = 403 to """{"error":{"code":403,"message":"Missing or insufficient permissions.","status":"PERMISSION_DENIED"}}"""
        OwnDatabase.queue("mine", listOf(film(modified = "2026-01-02T00:00:00.000Z")))
        val error = runCatching { OwnDatabase.send("mine") }.exceptionOrNull()
        assertEquals("PERMISSION_DENIED", (error as OwnDatabase.Refused).reason)
        assertEquals(1, OwnDatabase.waiting("mine"))
        OwnDatabase.queue("mine", listOf(film(modified = "2026-01-01T00:00:00.000Z")))
        commit = 200 to "{}"
        OwnDatabase.send("mine")
        assertTrue("2026-01-02" in commits().last().body)
        assertEquals(0, OwnDatabase.waiting("mine"))
    }

    @Test
    fun afterARestartTheSessionIsRenewedAndAnEndedOneAsksToSignInAgain() {
        OwnDatabase.signIn("mine", "me@example.com", "secret", "public")
        OwnDatabase.init(store) // as after a restart: only what is on disk is left
        OwnDatabase.queue("mine", listOf(film()))
        OwnDatabase.send("mine")
        assertEquals("Bearer id-2", commits().single().signedAs)

        OwnDatabase.init(store)
        renew = 400 to """{"error":{"code":400,"message":"TOKEN_EXPIRED","status":"INVALID_ARGUMENT"}}"""
        OwnDatabase.queue("mine", listOf(film("tt9")))
        assertTrue(runCatching { OwnDatabase.send("mine") }.isFailure)
        assertTrue(OwnDatabase.needsSignIn("mine"))
        assertEquals(1, OwnDatabase.waiting("mine"))
        OwnDatabase.signIn("mine", "me@example.com", "new secret", "public")
        assertFalse(OwnDatabase.needsSignIn("mine"))
        assertEquals(1, OwnDatabase.waiting("mine")) // kept for the same user
    }

    @Test
    fun theProjectComesFromTheSessionAndTheKeyIsAskedOnlyOnce() {
        assertFalse(OwnDatabase.knowsProject("mine"))
        assertTrue(runCatching { OwnDatabase.signIn("mine", "me@example.com", "secret") }.isFailure) // no key yet
        OwnDatabase.signIn("mine", "me@example.com", "secret", "public")
        assertTrue(OwnDatabase.knowsProject("mine"))
        OwnDatabase.signIn("mine", "me@example.com", "secret")
        OwnDatabase.queue("mine", listOf(film()))
        OwnDatabase.send("mine")
        assertEquals("/v1/projects/their-project/databases/(default)/documents:commit", commits().single().path)
        OwnDatabase.forget("mine")
        assertFalse(OwnDatabase.knowsProject("mine"))
    }

    @Test
    fun aWrongPasswordChangesNothing() {
        signIn = 400 to """{"error":{"code":400,"message":"INVALID_LOGIN_CREDENTIALS"}}"""
        val error = runCatching { OwnDatabase.signIn("mine", "me@example.com", "wrong", "public") }.exceptionOrNull()
        assertEquals("INVALID_LOGIN_CREDENTIALS", (error as OwnDatabase.Refused).reason)
        assertFalse(OwnDatabase.isOn("mine"))
    }

    @Test
    fun signingOutForgetsEverythingOnTheTv() {
        OwnDatabase.signIn("mine", "me@example.com", "secret", "public")
        OwnDatabase.queue("mine", listOf(film()))
        OwnDatabase.forget("mine")
        assertTrue(store.all.isEmpty())
    }

    @Test
    fun onlyChangedHeartsAndThumbsAreWritten() {
        fun like(id: String) = id to Stremio.Like(id, "Name", "movie")
        val before = JSONObject("""{"same":"liked","gone":"liked","markedHere":"liked"}""")
        val changes = OwnDatabase.likeChanges(before, mapOf(like("same"), like("new"), like("takenAway")), setOf("markedHere", "takenAway"), "now")
        assertEquals(mapOf("marks/new" to "liked", "marks/gone" to "none"),
            changes.associate { (path, fields) -> path to fields.getJSONObject("mark").getString("stringValue") })
    }

    @Test
    fun documentIdsHaveNoSlashes() {
        assertEquals("kitsu:12~a%2Fb%20c%2A", OwnDatabase.documentId("kitsu:12~a/b c*"))
        assertNull(OwnDatabase.document(Library.newItem("couchlight:database", "other", "", null)))
    }
}
