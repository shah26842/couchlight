package dev.alder

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * A second copy of the library in the viewer's own Firestore database, next to Stremio's. Off until the viewer signs in with
 * Firebase Authentication (Settings › Storage), with their own project's Web API key; without that nothing is ever
 * sent, and no project is named in this code. The database's rules let in one user
 * only, so another person's sign-in gets nothing. The TV keeps the session, never the password.
 *
 * The first sync copies the whole library; each later one, every save and every library load send what is newer. Saves
 * wait on the TV until the database takes them, and never hold up or fail Stremio's. Nothing is ever deleted there.
 *
 * users/{uid}/titles/{id} is a title with its whole library item; users/{uid}/marks/{id} is liked, disliked or none;
 * users/{uid}/hidden/{id} says whether a title is hidden from Continue Watching, with our whole item about that;
 * users/{uid}/settings/{group} are the app's settings ([OwnSettings]), the only thing that also comes back by itself.
 */
internal object OwnDatabase {
    private const val OURS = "couchlight:" // our own hidden library items: not titles
    private const val BATCH = 100
    private const val LIKES_EVERY_MS = 12 * 3_600_000L
    private const val KEYS_OF = "keysOf" // the user whose database has the API keys of this TV

    /** Where the services are; tests point these at an emulator. */
    internal class Hosts(
        val database: String = "https://firestore.googleapis.com",
        val accounts: String = "https://identitytoolkit.googleapis.com",
        val sessions: String = "https://securetoken.googleapis.com",
    )

    /** Why Firebase refused, by its own code (INVALID_LOGIN_CREDENTIALS, TOKEN_EXPIRED…). */
    class Refused(val reason: String) : IOException("own database: $reason")

    /** Everything else is saved, but Stremio's own server for hearts and thumbs didn't give them. */
    class NoLikes(cause: Throwable) : IOException("Stremio's likes didn't answer", cause)

    private class Session(val token: String, val until: Long)

    internal var hosts = Hosts()
    private var prefs: SharedPreferences? = null
    internal val sender = Executors.newSingleThreadExecutor { Thread(it, "own-database").apply { isDaemon = true } }
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, Session>()

    fun init(context: Context) = init(context.getSharedPreferences("own_database", Context.MODE_PRIVATE))

    internal fun init(store: SharedPreferences?) {
        prefs = store
        sessions.clear()
    }

    // Preferences are named by a hash of the Stremio sign-in, as in ProgressSaves, so no file holds the auth key itself.
    private fun account(authKey: String) = MessageDigest.getInstance("SHA-256").digest(authKey.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun read(name: String, authKey: String) = prefs?.getString("$name/${account(authKey)}", null)
    private fun savePrefix(authKey: String) = "save/${account(authKey)}/"

    // ---------- signing in ----------

    fun isOn(authKey: String) = read("session", authKey) != null
    fun email(authKey: String) = read("email", authKey).orEmpty()
    fun userId(authKey: String) = read("user", authKey).orEmpty()
    fun waiting(authKey: String): Int = savePrefix(authKey).let { prefix -> prefs?.all.orEmpty().keys.count { it.startsWith(prefix) } }

    /** Whether the hearts and thumbs have come over at least once since signing in. */
    fun hasLikes(authKey: String) = read("likes", authKey) != null

    /** The session ended (a new password, a disabled user): saves wait until the viewer signs in again. */
    fun needsSignIn(authKey: String) = read("ended", authKey) != null || !knowsProject(authKey)

    /** The project is known from an earlier sign-in, so only the email and password are needed. */
    fun knowsProject(authKey: String) = read("project", authKey) != null && read("key", authKey) != null

    /**
     * Blocks. Throws [Refused] for a wrong password and the like. [apiKey] is the project's Web API key: it names the
     * project and opens nothing by itself. The session names the project's ID, so nobody has to type that.
     */
    fun signIn(authKey: String, email: String, password: String, apiKey: String = key(authKey)) {
        val answer = account(apiKey, "signInWithPassword", JSONObject().put("email", email).put("password", password))
        val before = userId(authKey)
        val user = answer.getString("localId")
        val project = projectOf(answer.getString("idToken"))
        // Another user's or project's database: nothing of the last one counts there.
        if (before != user || read("project", authKey)?.let { it != project } == true) forget(authKey)
        keepSession(authKey, answer.getString("idToken"), answer.getString("refreshToken"), answer.getString("expiresIn"))
        val id = account(authKey)
        prefs?.edit()?.putString("email/$id", email)?.putString("user/$id", user)
            ?.putString("project/$id", project)?.putString("key/$id", apiKey)?.apply()
    }

    /** A Firebase session is a JWT, and its "aud" is the project's ID. */
    private fun projectOf(token: String): String =
        JSONObject(Library.decodeBase64(token.split('.')[1].replace('-', '+').replace('_', '/')).decodeToString()).getString("aud")

    /** Blocks. Asks for the [old] password too, since Firebase wants a fresh sign-in for this; it ends every other session. */
    fun changePassword(authKey: String, old: String, new: String) {
        val email = email(authKey)
        val fresh = account(key(authKey), "signInWithPassword", JSONObject().put("email", email).put("password", old)).getString("idToken")
        account(key(authKey), "update", JSONObject().put("idToken", fresh).put("password", new))
        signIn(authKey, email, new)
    }

    /** Signs out on this TV and drops what still waited. The database keeps what it has. */
    @Synchronized
    fun forget(authKey: String) {
        val store = prefs ?: return
        val edit = store.edit()
        val id = account(authKey)
        for (name in listOf("session", "email", "user", "project", "key", "ended", "sent", "likes", "likesAt", "settings")) edit.remove("$name/$id")
        if (store.getString(KEYS_OF, null) == userId(authKey)) edit.remove(KEYS_OF)
        store.all.keys.filter { it.startsWith(savePrefix(authKey)) }.forEach { edit.remove(it) }
        edit.apply()
        sessions.remove(id)
    }

    private fun account(apiKey: String, method: String, body: JSONObject) =
        answer(Http.post("${hosts.accounts}/v1/accounts:$method?key=${URLEncoder.encode(apiKey, "UTF-8")}", body.put("returnSecureToken", true).toString()))

    private fun key(authKey: String): String = read("key", authKey) ?: throw Refused("SIGNED_OUT")
    private fun documents(authKey: String) = "projects/${read("project", authKey) ?: throw Refused("SIGNED_OUT")}/databases/(default)/documents"

    private fun answer(body: String): JSONObject {
        val json = JSONObject(body)
        json.optJSONObject("error")?.let { error ->
            val said = error.optString("message").substringBefore(' ')
            throw Refused(if (said == said.uppercase() && said.isNotEmpty()) said else error.optString("status").ifEmpty { "HTTP ${error.optInt("code")}" })
        }
        return json
    }

    private fun keepSession(authKey: String, token: String, refresh: String, seconds: String) {
        val id = account(authKey)
        sessions[id] = Session(token, System.currentTimeMillis() + seconds.toLong() * 1000 - 300_000)
        prefs?.edit()?.putString("session/$id", refresh)?.remove("ended/$id")?.apply()
    }

    /** A token for the database, renewed when it's nearly an hour old. */
    private fun token(authKey: String): String {
        val id = account(authKey)
        sessions[id]?.takeIf { it.until > System.currentTimeMillis() }?.let { return it.token }
        val refresh = read("session", authKey) ?: throw Refused("SIGNED_OUT")
        try {
            val answer = answer(Http.post("${hosts.sessions}/v1/token?key=${key(authKey)}",
                JSONObject().put("grant_type", "refresh_token").put("refresh_token", refresh).toString()))
            keepSession(authKey, answer.getString("id_token"), answer.getString("refresh_token"), answer.getString("expires_in"))
        } catch (e: Refused) {
            if (e.reason in ENDED) prefs?.edit()?.putString("ended/$id", e.reason)?.apply()
            throw e
        }
        return sessions.getValue(id).token
    }

    private val ENDED = setOf("TOKEN_EXPIRED", "USER_DISABLED", "USER_NOT_FOUND", "INVALID_REFRESH_TOKEN")

    // ---------- saving ----------

    /** Call with the account's whole library: what is newer than the database's copy goes there, in the background. */
    fun learn(authKey: String, library: List<JSONObject>) {
        if (isOn(authKey)) sender.execute {
            runCatching { sync(authKey, library) }
            Quiet.rest()
            runCatching { OwnSettings.sync(authKey) }
        }
    }

    /** Keeps [items] for the database and sends them, and whatever still waited, in the background. */
    fun save(authKey: String, items: List<JSONObject>) {
        if (!isOn(authKey)) return
        queue(authKey, items)
        sender.execute { Quiet.rest(); runCatching { send(authKey) } }
    }

    /** Sends everything in [library] that the database doesn't have yet, or has an older version of. Blocks.
     *  With [asked], the viewer wants it now: hearts and thumbs too, whenever they were last read, or [NoLikes]. */
    internal fun sync(authKey: String, library: List<JSONObject>, asked: Boolean = false) {
        Quiet.rest()
        knowSent(authKey)
        val sent = sent(authKey)
        queue(authKey, library.filter { item -> document(item)?.let { (path, fields) -> modified(fields) > sent.optString(path) } ?: false })
        send(authKey)
        Quiet.rest()
        val likes = runCatching { syncLikes(authKey, library, asked) }
        Quiet.rest()
        send(authKey)
        if (asked) likes.onFailure { throw NoLikes(it) }
    }

    @Synchronized
    internal fun queue(authKey: String, items: List<JSONObject>) = keepWaiting(authKey, items.mapNotNull(::document))

    @Synchronized
    private fun keepWaiting(authKey: String, documents: List<Pair<String, JSONObject>>) {
        val store = prefs ?: return
        val edit = store.edit()
        documents.forEach { (path, fields) ->
            val key = savePrefix(authKey) + path
            val old = store.getString(key, null)?.let { modified(JSONObject(it)) }
            if (old == null || modified(fields) >= old) edit.putString(key, fields.toString())
        }
        edit.apply()
    }

    private fun modified(fields: JSONObject) = fields.optJSONObject("modified")?.optString("stringValue").orEmpty()

    /** Sends everything that waits; what the database doesn't take stays for next time. Blocks. */
    internal fun send(authKey: String) {
        if (!isOn(authKey)) return
        knowSent(authKey)
        val prefix = savePrefix(authKey)
        val saves = prefs?.all.orEmpty().filterKeys { it.startsWith(prefix) }.mapValues { it.value as String }
        saves.entries.chunked(BATCH).forEach { batch ->
            val writes = batch.map { (key, fields) ->
                JSONObject().put("update", JSONObject().put("name", home(authKey) + key.removePrefix(prefix)).put("fields", JSONObject(fields)))
            }
            commit(authKey, writes)
            taken(authKey, batch)
        }
    }

    private fun home(authKey: String) = "${documents(authKey)}/users/${userId(authKey)}/"
    private fun signed(authKey: String) = mapOf("Authorization" to "Bearer ${token(authKey)}")

    @Synchronized
    private fun taken(authKey: String, batch: List<Map.Entry<String, String>>) {
        val store = prefs ?: return
        val edit = store.edit()
        val sent = sent(authKey)
        batch.forEach { (key, fields) ->
            if (store.getString(key, null) == fields) edit.remove(key) // else saved again meanwhile
            sent.put(key.removePrefix(savePrefix(authKey)), modified(JSONObject(fields)))
        }
        edit.putString("sent/${account(authKey)}", sent.toString()).apply()
    }

    /** What the database has, as far as this TV knows: document path to when it was changed. */
    private fun sent(authKey: String) = JSONObject(read("sent", authKey) ?: "{}")
    private fun keepSent(authKey: String, sent: JSONObject) = prefs?.edit()?.putString("sent/${account(authKey)}", sent.toString())?.apply()

    /** Asks the database itself once after signing in, so an older copy never replaces a newer one. */
    private fun knowSent(authKey: String) {
        if (read("sent", authKey) == null) keepSent(authKey, stored(authKey))
    }

    private fun stored(authKey: String): JSONObject {
        val found = JSONObject()
        for (kind in listOf("titles", "marks", "hidden"))
            documents(authKey, kind, "&mask.fieldPaths=modified").forEach { (id, fields) -> found.put("$kind/$id", modified(fields)) }
        return found
    }

    /** The fields of every document of this [kind] below the signed-in user, by the document's ID. */
    private fun documents(authKey: String, kind: String, only: String = ""): Map<String, JSONObject> {
        val found = linkedMapOf<String, JSONObject>()
        var page = ""
        do {
            val answer = answer(Http.get("${hosts.database}/v1/${home(authKey)}$kind?pageSize=300$only&pageToken=" +
                URLEncoder.encode(page, "UTF-8"), headers = signed(authKey)))
            answer.optJSONArray("documents")?.objects().orEmpty().forEach { doc ->
                found[doc.getString("name").substringAfterLast('/')] = doc.optJSONObject("fields") ?: JSONObject()
            }
            page = answer.optString("nextPageToken")
        } while (page.isNotEmpty())
        return found
    }

    // ---------- settings ----------

    /**
     * Brings the settings on this TV and in the database together, and returns the names of those that came here. [more] are
     * fields that a group's document gets besides its settings. Blocks.
     */
    internal fun syncSettings(authKey: String, groups: List<OwnSettings.Group>, more: Map<String, JSONObject> = emptyMap()): Set<String> {
        val store = prefs ?: return emptySet()
        val there = documents(authKey, "settings")
        val last = JSONObject(read("settings", authKey) ?: "{}")
        val came = linkedSetOf<String>()
        val writes = mutableListOf<JSONObject>()
        val user = userId(authKey)
        for (group in groups) {
            // The keys are for the whole TV, but a person's own: another profile's database doesn't get them.
            if (group.id == OwnSettings.KEYS && store.getString(KEYS_OF, user) != user) continue
            val before = last.optJSONObject(group.id)?.let { all -> all.keys().asSequence().associateWith { all.getString(it) } }
            val merged = OwnSettings.take(group, there[group.id] ?: JSONObject(), before)
            came += merged.into.keys
            if (merged.out.isNotEmpty()) writes += OwnSettings.write(home(authKey) + "settings/" + group.id, merged.out, more[group.id])
            last.put(group.id, JSONObject(merged.both))
            if (group.id == OwnSettings.KEYS && merged.both.isNotEmpty()) store.edit().putString(KEYS_OF, user).apply()
        }
        if (writes.isNotEmpty()) commit(authKey, writes)
        store.edit().putString("settings/${account(authKey)}", last.toString()).apply() // a write that failed is made again next time
        return came
    }

    private fun commit(authKey: String, writes: List<JSONObject>) =
        answer(Http.post("${hosts.database}/v1/${documents(authKey)}:commit", JSONObject().put("writes", JSONArray(writes)).toString(), headers = signed(authKey)))

    // ---------- and back into Stremio ----------

    /**
     * What the database has and the account's [library] in Stremio lacks, or has an older version of: titles with all their
     * history, likes, "Not for me" and what's hidden. Blocks.
     */
    internal fun missing(authKey: String, library: List<JSONObject>): List<JSONObject> {
        val known = library.associate { it.optString("_id") to it.optString("_mtime") }
        fun JSONObject.words(name: String) = optJSONObject(name)?.optString("stringValue").orEmpty()
        val whole = (documents(authKey, "titles").values + documents(authKey, "hidden").values)
            .mapNotNull { fields -> runCatching { JSONObject(fields.words("item")) }.getOrNull() }
        val hearts = stremioLikes(authKey) // those are safe in a place of their own there
        val marks = documents(authKey, "marks").mapNotNull { (document, fields) ->
            val title = java.net.URLDecoder.decode(document, "UTF-8")
            val id = when (fields.words("mark")) {
                "liked" -> if (title in hearts) return@mapNotNull null else Library.likedId(fields.words("type"), title)
                "disliked" -> Library.notForMeId(fields.words("type"), title)
                else -> return@mapNotNull null
            }
            Library.newItem(id, "other", fields.words("name"), null).also { Library.setMark(it, true); it.put("_mtime", fields.words("modified")) }
        }
        return (whole + marks).filter { item -> known[item.optString("_id")]?.let { it < item.optString("_mtime") } ?: item.optString("_id").isNotEmpty() }
    }

    /** The titles with a heart or thumbs up in Stremio, as last read. */
    fun stremioLikes(authKey: String): Set<String> = JSONObject(read("likes", authKey) ?: "{}").keys().asSequence().toSet()

    /** Hearts and thumbs, which Stremio keeps outside the library: twice a day, only the ones that changed. */
    private fun syncLikes(authKey: String, library: List<JSONObject>, asked: Boolean) {
        val last = read("likesAt", authKey)?.toLongOrNull() ?: 0
        if (!asked && System.currentTimeMillis() - last < LIKES_EVERY_MS) return
        val markedHere = Library.markedHere(library)
        fun askAgainIn(ms: Long) = prefs?.edit()
            ?.putString("likesAt/${account(authKey)}", (System.currentTimeMillis() - LIKES_EVERY_MS + ms).toString())?.apply()
        askAgainIn(3_600_000) // that server is often slow: a failure waits an hour, not until the next library load
        val now = Stremio.likes(authKey).associateBy { it.id }
        val before = JSONObject(read("likes", authKey) ?: "{}")
        keepWaiting(authKey, likeChanges(before, now, markedHere, Library.now()))
        prefs?.edit()?.putString("likes/${account(authKey)}", JSONObject(now.mapValues { "liked" }).toString())
            ?.apply()
        askAgainIn(LIKES_EVERY_MS)
    }

    internal fun likeChanges(before: JSONObject, now: Map<String, Stremio.Like>, markedHere: Set<String>, at: String): List<Pair<String, JSONObject>> =
        now.values.filter { !before.has(it.id) && it.id !in markedHere }.map { mark(it.id, it.name, it.type, "liked", at) } +
            before.keys().asSequence().filter { it !in now && it !in markedHere }.map { mark(it, "", "", "none", at) }

    // ---------- documents ----------

    private fun mark(id: String, name: String, type: String, mark: String, modified: String) = "marks/" + documentId(id) to
        JSONObject().put("name", string(name)).put("type", string(type)).put("mark", string(mark)).put("modified", string(modified))

    /** Where [item] goes, and as what; null for our own hidden items that aren't about a title. */
    internal fun document(item: JSONObject): Pair<String, JSONObject>? {
        val id = item.optString("_id")
        val on = item.state.optInt("flaggedWatched") > 0
        Library.notForMeTitle(id)?.let { (type, title) ->
            return mark(title, item.optString("name"), type, if (on) "disliked" else "none", item.optString("_mtime"))
        }
        Library.likedTitle(id)?.let { (type, title) ->
            return mark(title, item.optString("name"), type, if (on) "liked" else "none", item.optString("_mtime"))
        }
        Library.hiddenTitle(id)?.let { (type, title) ->
            return "hidden/" + documentId(title) to JSONObject().put("name", string(item.optString("name"))).put("type", string(type))
                .put("hidden", JSONObject().put("booleanValue", on)).put("modified", string(item.optString("_mtime"))).put("item", string(item.toString()))
        }
        if (id.isEmpty() || id.startsWith(OURS)) return null
        return "titles/" + documentId(id) to JSONObject()
            .put("name", string(item.optString("name")))
            .put("type", string(item.optString("type")))
            .put("inLibrary", JSONObject().put("booleanValue", !item.optBoolean("removed")))
            .put("timesWatched", JSONObject().put("integerValue", item.state.optInt("timesWatched").toString()))
            .put("lastWatched", string(item.state.text("lastWatched").orEmpty()))
            .put("modified", string(item.optString("_mtime")))
            .put("item", string(item.toString()))
    }

    private fun string(value: String) = JSONObject().put("stringValue", value)

    /** A slash would start a new level. */
    internal fun documentId(id: String) = URLEncoder.encode(id, "UTF-8")
        .replace("+", "%20").replace("*", "%2A").replace("%7E", "~").replace("%3A", ":")
}
