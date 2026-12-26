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
 * A second copy of the library in our own Firestore database, next to Stremio's.
 *
 * It is only for accounts that hold its token: a hidden library item, [TOKEN_ID], with 64 hex digits as its video id.
 * Without that item nothing is ever sent. The database's rules compare the token's SHA-256, so neither this code nor the
 * app file holds anything secret. Saves wait on the TV until the database takes them, and never hold up or fail Stremio's.
 *
 * stats/{token}/titles/{id} is a title with its whole library item; stats/{token}/marks/{id} is liked, loved, disliked or none.
 */
internal object OwnDatabase {
    const val TOKEN_ID = "couchlight:database"
    private const val OURS = "couchlight:"
    private const val DOCUMENTS = "projects/your-project/databases/(default)/documents"
    private const val BATCH = 100

    internal var host = "https://firestore.googleapis.com"
    private var prefs: SharedPreferences? = null
    private val sender = Executors.newSingleThreadExecutor { Thread(it, "own-database").apply { isDaemon = true } }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("own_database", Context.MODE_PRIVATE)
    }

    internal fun init(store: SharedPreferences?) {
        prefs = store
    }

    // Preferences are named by a hash of the sign-in, as in ProgressSaves, so no file holds the auth key itself.
    private fun account(authKey: String) = MessageDigest.getInstance("SHA-256").digest(authKey.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun token(authKey: String): String? = prefs?.getString("token/" + account(authKey), null)

    fun isOn(authKey: String) = token(authKey) != null

    fun waiting(authKey: String): Int = "save/${account(authKey)}/".let { prefix -> prefs?.all.orEmpty().keys.count { it.startsWith(prefix) } }

    /** Call with the account's whole library: finds the token, or forgets it once the account no longer has one. */
    fun learn(authKey: String, library: List<JSONObject>) {
        val store = prefs ?: return
        val found = library.firstOrNull { it.optString("_id") == TOKEN_ID }?.optJSONObject("state")?.optString("video_id")
            ?.takeIf { Regex("[0-9a-f]{64}").matches(it) }
        if (found == null) {
            if (isOn(authKey)) forget(authKey)
            return
        }
        if (found != token(authKey)) store.edit().putString("token/" + account(authKey), found).apply()
        if (waiting(authKey) > 0) sender.execute { runCatching { send(authKey) } }
    }

    /** Keeps [items] for the database and sends them, and whatever still waited, in the background. */
    fun save(authKey: String, items: List<JSONObject>) {
        if (!isOn(authKey)) return
        queue(authKey, items)
        sender.execute { runCatching { send(authKey) } }
    }

    @Synchronized
    internal fun queue(authKey: String, items: List<JSONObject>) {
        val store = prefs ?: return
        val edit = store.edit()
        items.mapNotNull(::document).forEach { (path, fields) ->
            val key = "save/${account(authKey)}/$path"
            val old = store.getString(key, null)?.let { modified(JSONObject(it)) }
            if (old == null || modified(fields) >= old) edit.putString(key, fields.toString())
        }
        edit.apply()
    }

    private fun modified(fields: JSONObject) = fields.getJSONObject("modified").getString("stringValue")

    /** Sends everything that waits; what the database doesn't take stays for next time. */
    internal fun send(authKey: String) {
        val token = token(authKey) ?: return
        val prefix = "save/${account(authKey)}/"
        val saves = prefs?.all.orEmpty().filterKeys { it.startsWith(prefix) }.mapValues { it.value as String }
        saves.entries.chunked(BATCH).forEach { batch ->
            val writes = batch.map { (key, fields) ->
                JSONObject().put("update", JSONObject()
                    .put("name", "$DOCUMENTS/stats/$token/${key.removePrefix(prefix)}").put("fields", JSONObject(fields)))
            }
            val answer = Http.post("$host/v1/$DOCUMENTS:commit", JSONObject().put("writes", JSONArray(writes)).toString())
            JSONObject(answer).optJSONObject("error")?.let { throw IOException("own database: ${it.optInt("code")}") }
            sent(batch)
        }
    }

    @Synchronized
    private fun sent(batch: List<Map.Entry<String, String>>) {
        val store = prefs ?: return
        val edit = store.edit()
        batch.forEach { (key, fields) -> if (store.getString(key, null) == fields) edit.remove(key) } // else saved again meanwhile
        edit.apply()
    }

    @Synchronized
    fun forget(authKey: String) {
        val store = prefs ?: return
        val edit = store.edit().remove("token/" + account(authKey))
        store.all.keys.filter { it.startsWith("save/${account(authKey)}/") }.forEach(edit::remove)
        edit.apply()
    }

    /** Where [item] goes, and as what; null for our own hidden items that aren't about a title. */
    internal fun document(item: JSONObject): Pair<String, JSONObject>? {
        val id = item.optString("_id")
        Library.notForMeTitle(id)?.let { (type, title) ->
            return "marks/" + documentId(title) to JSONObject()
                .put("name", string(item.optString("name")))
                .put("type", string(type))
                .put("mark", string(if (item.state.optInt("flaggedWatched") > 0) "disliked" else "none"))
                .put("modified", string(item.optString("_mtime")))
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

    /** A slash would start a new level. The same form as the import script's, so both write to one document. */
    internal fun documentId(id: String) = URLEncoder.encode(id, "UTF-8")
        .replace("+", "%20").replace("*", "%2A").replace("%7E", "~").replace("%3A", ":")
}
