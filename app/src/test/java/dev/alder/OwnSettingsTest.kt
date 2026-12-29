package dev.alder

import android.content.SharedPreferences
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/** Settings that go to the viewer's own database and come back on another TV, and a library that goes back into Stremio. */
class OwnSettingsTest {
    private val session = "head.eyJhdWQiOiJ0aGVpci1wcm9qZWN0In0.sign"
    private val documents = sortedMapOf<String, JSONObject>() // what the database holds, by path below the project
    private var user = "me"
    private var refuses = false
    private lateinit var server: HttpServer
    private val realHosts = OwnDatabase.hosts

    /** As the real one does: a write with a mask changes the named fields only, and one that's missing in it goes away. */
    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val body = exchange.requestBody.readBytes().decodeToString()
            val answer = when {
                path.contains("accounts:") -> """{"idToken":"$session","refreshToken":"r","expiresIn":"3600","localId":"$user"}"""
                path == "/v1/token" -> """{"id_token":"id-2","refresh_token":"r","expires_in":"3600"}"""
                path.endsWith(":commit") && refuses -> """{"error":{"code":403,"message":"No.","status":"PERMISSION_DENIED"}}"""
                path.endsWith(":commit") -> "{}".also { JSONObject(body).getJSONArray("writes").objects().forEach(::write) }
                else -> path.substringAfter("/documents/").let { below ->
                    JSONObject().put("documents", JSONArray(documents.filterKeys { it.substringBeforeLast('/') == below }
                        .map { (name, fields) -> JSONObject().put("name", "x/$name").put("fields", fields) })).toString()
                }
            }.toByteArray()
            exchange.sendResponseHeaders(200, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
        }
        server.start()
        val at = "http://127.0.0.1:${server.address.port}"
        OwnDatabase.hosts = OwnDatabase.Hosts(at, at, at)
    }

    private fun write(write: JSONObject) {
        val update = write.getJSONObject("update")
        val fields = update.getJSONObject("fields")
        val name = update.getString("name").substringAfter("/documents/")
        val mask = write.optJSONObject("updateMask") ?: return documents.set(name, fields)
        val all = documents.getOrPut(name) { JSONObject() }
        val paths = mask.getJSONArray("fieldPaths")
        for (i in 0 until paths.length()) {
            val field = paths.getString(i).removeSurrounding("`")
            if (fields.has(field)) all.put(field, fields.get(field)) else all.remove(field)
        }
    }

    @After fun stop() {
        server.stop(0)
        OwnDatabase.hosts = realHosts
        OwnDatabase.init(null as SharedPreferences?)
    }

    private inner class Tv(val id: String, val profile: String = "1") {
        val settings = TestPrefs(); val search = TestPrefs(); val launcher = TestPrefs(); val dates = TestPrefs(); val gemini = TestPrefs(); val sources = TestPrefs()
        private val store = TestPrefs()
        fun signIn() { OwnDatabase.init(store); OwnDatabase.signIn("mine", "me@example.com", "secret", "public") }
        fun signOut() { OwnDatabase.init(store); OwnDatabase.forget("mine") }
        fun sync(): Set<String> {
            OwnDatabase.init(store)
            return OwnDatabase.syncSettings("mine", OwnSettings.groups(profile, id, settings, search, launcher, dates, gemini, sources))
        }
    }

    /** A movie that one TV found a good source for isn't looked for by the other one again. */
    @Test fun whichMoviesWaitIsKnownOnEveryTv() {
        val old = Tv("old").apply { sources.edit().putString("tt1", "waiting 2026-12-29T18:00:00.000Z").putString("tt2", "there").apply(); signIn(); sync() }
        val new = Tv("new").apply { signIn(); sync() }
        assertEquals(mapOf("tt1" to "waiting 2026-12-29T18:00:00.000Z", "tt2" to "there"), new.sources.all)
        new.sources.edit().putString("tt1", "good 2026-12-30T18:00:00.000Z 2160").apply()
        new.sync(); old.sync()
        assertEquals("good 2026-12-30T18:00:00.000Z 2160", old.sources.all["tt1"])
    }

    @Test fun aNewTvGetsWhatTheOtherOneHas() {
        val old = Tv("old").apply {
            settings.edit().putInt("subPercent", 120).putString("skipIntros", "off").putBoolean("classicHome@1", true).putBoolean("showTab:anime@1", false)
                .putStringSet("hiddenRows@1", mutableSetOf("New", "Best")).putInt("displayHeight", 1080).putString("title:tt1@1", """{"audio":"fa"}""")
                .putString("mdblistKey", "m-key").putString("release@2", "web").putString("hidden@1", "{}").apply()
            search.edit().putString("recent:1", "dune\nwhiplash").apply()
            launcher.edit().putString("front", "app.a\napp.b").putBoolean("on", true).apply()
            dates.edit().putString("tt1", "2026-01-01T00:00:00.000Z").apply()
            gemini.edit().putString("key", "g-key").apply()
            signIn()
        }
        assertEquals(emptySet<String>(), old.sync())
        assertEquals("everything is below the signed-in user", setOf("users/me/settings"), documents.keys.map { it.substringBeforeLast('/') }.toSet())
        assertEquals(setOf("added", "app", "keys", "titles", "tv-old"), documents.keys.map { it.substringAfterLast('/') }.toSet())
        val app = documents.getValue("users/me/settings/app")
        assertEquals("120", app.getJSONObject("subPercent").getString("integerValue"))
        assertFalse("another profile's, the account's own, and the Home button", app.has("release") || app.has("hidden") || app.has("on"))
        assertFalse("keys have a place of their own", "g-key" in documents.filterKeys { !it.endsWith("/keys") }.values.toString())

        val new = Tv("new", profile = "3").apply { settings.edit().putInt("subPercent", 80).putBoolean("matchFrameRate", false).apply(); signIn() }
        assertTrue("subPercent" in new.sync())
        assertEquals(120, new.settings.getInt("subPercent", 0))
        assertEquals("off", new.settings.getString("skipIntros", null))
        assertTrue(new.settings.getBoolean("classicHome@3", false))
        assertFalse(new.settings.getBoolean("showTab:anime@3", true))
        assertEquals(setOf("New", "Best"), new.settings.getStringSet("hiddenRows@3", null))
        assertEquals("""{"audio":"fa"}""", new.settings.getString("title:tt1@3", null))
        assertEquals("m-key", new.settings.getString("mdblistKey", null))
        assertEquals("g-key", new.gemini.getString("key", null))
        assertEquals("dune\nwhiplash", new.search.getString("recent:3", null))
        assertEquals("2026-01-01T00:00:00.000Z", new.dates.getString("tt1", null))
        assertFalse("the other TV's own", new.settings.contains("displayHeight") || new.launcher.contains("front") || new.launcher.contains("on"))

        val again = Tv("old").apply { signIn() } // the first TV, after the app was installed again
        again.sync()
        assertEquals(1080, again.settings.getInt("displayHeight", 0))
        assertEquals("app.a\napp.b", again.launcher.getString("front", null))
    }

    @Test fun changesGoBothWays() {
        val a = Tv("a").apply { settings.edit().putInt("subPercent", 100).putString("ratings", "imdb").putBoolean("addonText", true).apply(); signIn(); sync() }
        val b = Tv("b").apply { signIn(); sync() }
        assertEquals("nothing new", emptySet<String>(), a.sync() + b.sync())

        a.settings.edit().putInt("subPercent", 130).remove("addonText").apply()
        b.settings.edit().putString("ratings", "both").apply()
        a.sync()
        assertEquals(setOf("subPercent", "addonText"), b.sync())
        assertEquals(130, b.settings.getInt("subPercent", 0))
        assertFalse(b.settings.contains("addonText"))
        assertEquals(setOf("ratings"), a.sync())
        assertEquals("both", a.settings.getString("ratings", null))

        a.settings.edit().putString("ratings", "imdb").apply(); b.settings.edit().putString("ratings", "letterboxd").apply()
        a.sync(); b.sync(); a.sync()
        assertEquals("changed on both: the last one to say so", listOf("letterboxd", "letterboxd"), listOf(a, b).map { it.settings.getString("ratings", null) })
    }

    /** Settings of a later version, and one that changed its kind since. */
    @Test fun anotherVersionsSettingsDoNoHarm() {
        documents["users/me/settings/app"] = JSONObject("""{"later":{"stringValue":"x"},"subPercent":{"stringValue":"huge"},"subColor":{"stringValue":"cyan"}}""")
        val tv = Tv("a").apply { settings.edit().putInt("subPercent", 90).putInt("subOffset", 5).apply(); signIn() }
        assertEquals(setOf("subColor"), tv.sync())
        assertEquals(90, tv.settings.getInt("subPercent", 0))
        assertFalse(tv.settings.contains("later"))
        val app = documents.getValue("users/me/settings/app")
        assertEquals("x", app.getJSONObject("later").getString("stringValue"))
        assertEquals("huge", app.getJSONObject("subPercent").getString("stringValue"))
        assertEquals("5", app.getJSONObject("subOffset").getString("integerValue"))
    }

    @Test fun aRefusedWriteIsMadeAgain() {
        val tv = Tv("a").apply { settings.edit().putInt("subPercent", 90).apply(); signIn() }
        refuses = true
        assertTrue(runCatching { tv.sync() }.isFailure)
        refuses = false
        tv.sync()
        assertEquals("90", documents.getValue("users/me/settings/app").getJSONObject("subPercent").getString("integerValue"))
    }

    /** The API keys are for everyone at the TV, but they are one person's. */
    @Test fun theKeysGoIntoOneDatabaseOnly() {
        val tv = Tv("a").apply { gemini.edit().putString("key", "g-key").apply(); signIn(); sync() }
        assertTrue("users/me/settings/keys" in documents)
        val store = TestPrefs().also { OwnDatabase.init(it) }
        store.edit().putString("keysOf", "me").apply() // on the same TV, someone else signs in for their own profile
        user = "guest"
        OwnDatabase.signIn("theirs", "guest@example.com", "secret", "public")
        OwnDatabase.syncSettings("theirs", OwnSettings.groups("2", "a", tv.settings, tv.search, tv.launcher, tv.dates, tv.gemini, tv.sources))
        assertFalse("users/guest/settings/keys" in documents)
        tv.signOut()
        assertEquals("the key itself stays in use", "g-key", tv.gemini.getString("key", null))
    }

    @Test fun whatStremioLostGoesBack() {
        val film = Library.newItem("tt1", "movie", "A Film", null).apply { put("_mtime", "2026-02-01T00:00:00.000Z"); state.put("timesWatched", 2) }
        val show = Library.newItem("tt2", "series", "A Show", null).apply { put("_mtime", "2026-02-01T00:00:00.000Z") }
        val not = Library.newItem(Library.notForMeId("series", "tt3"), "other", "Not This", null).also { Library.setMark(it, true) }
        val undone = Library.newItem(Library.likedId("movie", "tt4"), "other", "Once", null).also { Library.setMark(it, false) }
        val hidden = Library.hiddenItem("series", "tt5", JSONObject().put("name", "Later").put("timeOffset", 9L), true)
        val library = listOf(film, show, not, undone, hidden)
        Tv("a").signIn()
        OwnDatabase.queue("mine", library)
        OwnDatabase.send("mine")
        assertEquals(emptyList<JSONObject>(), OwnDatabase.missing("mine", library))

        val older = JSONObject(show.toString()).put("_mtime", "2026-01-01T00:00:00.000Z")
        val back = OwnDatabase.missing("mine", listOf(older)).associateBy { it.optString("_id") }
        assertEquals(setOf("tt1", "tt2", "couchlight:not-for-me:series:tt3", "couchlight:hidden:series:tt5"), back.keys)
        assertEquals(2, back.getValue("tt1").state.optInt("timesWatched"))
        assertEquals(setOf("tt3"), Library.notForMe(back.values.toList()))
        assertEquals(9L, Library.hidden(back.values.toList(), JSONObject()).first.getJSONObject("tt5").optLong("timeOffset"))
        assertNull(back["couchlight:liked:movie:tt4"])
    }
}
