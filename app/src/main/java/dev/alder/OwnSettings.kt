package dev.alder

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * The app's settings in the viewer's own database ([OwnDatabase]), both ways, so a new TV has them as soon as the viewer
 * signs in there. Always below the signed-in user: users/{uid}/settings/{group}, with a field for each setting.
 *
 * What was changed on this TV since the last time goes there, and what was changed elsewhere comes here; where both
 * changed, this TV's counts. The first time on a TV, what's there counts. A name that this version doesn't know stays as it
 * is there, and a value of the wrong kind is passed over, so older and newer versions can share a database.
 *
 * The groups are app (the viewer's choices), tv-{id} (the ones about this TV, which come back to it alone), titles (audio
 * and subtitles picked for a title), added (since when a title is in the library), sources (which new movies wait for a good
 * one, [GoodSources]) and keys (the viewer's own API keys, which
 * go to no other place, and never into Stremio). PINs and sign-ins stay on the TV.
 */
internal object OwnSettings {
    /** How the app keeps a value, and so the kind the database must have for it. */
    enum class Kind { SWITCH, NUMBER, WORDS, SET }
    class Place(val prefs: SharedPreferences, val key: String, val kind: Kind)
    /** One document: the names it has on this TV now, and where a name is kept; null for one that isn't ours. */
    class Group(val id: String, val names: () -> Collection<String>, val place: (String) -> Place?)

    private const val CHANGED = "changed" // fields for whoever looks at the database, not settings
    private const val TV_NAME = "tvName"

    private val EVERYONES = mapOf(
        "alwaysList" to Kind.SWITCH, "addonText" to Kind.SWITCH, "sourcesBySize" to Kind.SWITCH, "skipIntros" to Kind.WORDS,
        "maxSizeGb" to Kind.NUMBER, "clearDialogue" to Kind.SWITCH, "pictureFit" to Kind.WORDS, "subPercent" to Kind.NUMBER,
        "subOffset" to Kind.NUMBER, "subColor" to Kind.WORDS, "subBackground" to Kind.SWITCH, "ratings" to Kind.WORDS,
        "episodeBadges" to Kind.WORDS, "appLanguage" to Kind.WORDS, "searchTalks" to Kind.SWITCH,
    )
    private val PROFILES = mapOf(
        "release" to Kind.WORDS, "dub" to Kind.WORDS, "audioLang" to Kind.WORDS, "audioFallback" to Kind.WORDS,
        "subLang" to Kind.WORDS, "subPref" to Kind.WORDS, "recentSubLangs" to Kind.WORDS, "recentAudioLangs" to Kind.WORDS,
        "blurThumbnails" to Kind.SWITCH, "hiddenRows" to Kind.SET, "startTab" to Kind.WORDS, "tabOrder" to Kind.WORDS,
        "showMovies" to Kind.SWITCH, "showShows" to Kind.SWITCH, "showLive" to Kind.SWITCH, "showLibrary" to Kind.SWITCH,
        "featuredHome" to Kind.SWITCH, "classicHome" to Kind.SWITCH, "wideContinue" to Kind.SWITCH,
    )
    private const val TAB = "showTab:" // and one for each tab of an add-on
    private const val SEARCHES = "recentSearches"
    private val TVS = mapOf(
        "maxHeight" to Kind.NUMBER, "displayHeight" to Kind.NUMBER, "hdrPref" to Kind.WORDS, "surroundPref" to Kind.WORDS,
        "matchFrameRate" to Kind.SWITCH, "decodeAudio" to Kind.SWITCH, "uiScale" to Kind.NUMBER, "videoPlayer" to Kind.WORDS,
    )
    private const val APP_ORDER = "appOrder"

    private var app: Context? = null
    fun init(context: Context) { app = context.applicationContext }

    /** Blocks; call it on [OwnDatabase.sender]. For the profile in use only. Returns whether anything came here. */
    fun sync(authKey: String): Boolean {
        val c = app ?: return false
        val profile = Profiles.active(c)?.takeIf { it.authKey == authKey } ?: return false
        if (!OwnDatabase.isOn(authKey)) return false
        settle(c, profile.id)
        val came = OwnDatabase.syncSettings(authKey, groups(c, profile.id), mapOf("tv-${tvId(c)}" to JSONObject().put(TV_NAME, words(android.os.Build.MODEL))))
        if ("appLanguage" in came) Settings.setAppLanguage(c, prefs(c).getString("appLanguage", "").orEmpty())
        if (came.isNotEmpty()) android.os.Handler(android.os.Looper.getMainLooper()).post {
            Launcher.openHomes.toList().forEach { (it as? MainActivity)?.settingsCame() }
        }
        return came.isNotEmpty()
    }

    private fun prefs(c: Context, name: String = "settings") = c.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Settings that are still kept the way an earlier version did, or that Android itself keeps, get their place first. */
    private fun settle(c: Context, id: String) {
        Settings.hdrPref(c)
        Settings.subPref(c)
        val store = prefs(c)
        val edit = store.edit()
        if (!store.contains("audioLang@$id")) store.getString("audioLang", null)?.let { edit.putString("audioLang@$id", it) }
        if (!store.contains("blurThumbnails@$id") && store.contains("blurThumbnails")) edit.putBoolean("blurThumbnails@$id", store.getBoolean("blurThumbnails", false))
        val language = Settings.appLanguage(c)
        if (store.getString("appLanguage", "") != language) edit.putString("appLanguage", language)
        edit.apply()
    }

    private fun groups(c: Context, id: String): List<Group> {
        val dates = Library.listDates(c, id)
        return groups(id, tvId(c), prefs(c), prefs(c, "search"), prefs(c, "launcher"), dates, prefs(c, "gemini"), GoodSources.store(c, id))
    }

    internal fun groups(id: String, tv: String, settings: SharedPreferences, search: SharedPreferences, launcher: SharedPreferences,
                        dates: SharedPreferences, gemini: SharedPreferences, sources: SharedPreferences): List<Group> {
        val mine = "@$id"
        return listOf(
            Group("app", {
                EVERYONES.keys + PROFILES.keys + SEARCHES + settings.all.keys.filter { it.startsWith(TAB) && it.endsWith(mine) }.map { it.removeSuffix(mine) }
            }) { name ->
                EVERYONES[name]?.let { Place(settings, name, it) }
                    ?: PROFILES[name]?.let { Place(settings, name + mine, it) }
                    ?: if (name.startsWith(TAB)) Place(settings, name + mine, Kind.SWITCH)
                    else if (name == SEARCHES) Place(search, "recent:$id", Kind.WORDS) else null
            },
            Group("tv-$tv", { TVS.keys + APP_ORDER }) { name ->
                if (name == APP_ORDER) Place(launcher, "front", Kind.WORDS) else TVS[name]?.let { Place(settings, name, it) }
            },
            Group("titles", { settings.all.keys.filter { it.startsWith("title:") && it.endsWith(mine) }.map { it.removePrefix("title:").removeSuffix(mine) } }) { name ->
                Place(settings, "title:$name$mine", Kind.WORDS).takeIf { name != CHANGED }
            },
            Group("added", { dates.all.keys }) { name -> Place(dates, name, Kind.WORDS).takeIf { name != CHANGED } },
            Group("sources", { sources.all.keys }) { name -> Place(sources, name, Kind.WORDS).takeIf { name != CHANGED } },
            Group(KEYS, { listOf("gemini", "mdblist") }) { name ->
                when (name) {
                    "gemini" -> Place(gemini, "key", Kind.WORDS)
                    "mdblist" -> Place(settings, "mdblistKey", Kind.WORDS)
                    else -> null
                }
            },
        )
    }

    const val KEYS = "keys"

    /** This TV, the same one after the app was installed again. Android's own number for it stays here: this is a hash of it. */
    @android.annotation.SuppressLint("HardwareIds")
    private fun tvId(c: Context): String {
        val number = android.provider.Settings.Secure.getString(c.contentResolver, android.provider.Settings.Secure.ANDROID_ID).orEmpty()
        return MessageDigest.getInstance("SHA-256").digest("couchlight:$number".toByteArray()).take(6).joinToString("") { "%02x".format(it) }
    }

    // ---------- values ----------

    private fun words(value: String) = JSONObject().put("stringValue", value)

    /** [value] as the database writes it, always in the same words, so two can be compared; null when it isn't of this [kind]. */
    private fun written(kind: Kind, value: Any?): String? = when (kind) {
        Kind.SWITCH -> (value as? Boolean)?.let { JSONObject().put("booleanValue", it) }
        Kind.NUMBER -> (value as? Int)?.let { JSONObject().put("integerValue", it.toString()) }
        Kind.WORDS -> (value as? String)?.let(::words)
        Kind.SET -> (value as? Set<*>)?.let { all ->
            JSONObject().put("arrayValue", JSONObject().put("values", JSONArray(all.map { it.toString() }.sorted().map(::words))))
        }
    }?.toString()

    /** The value in a [field] of the database; null when it isn't of this [kind]. */
    private fun read(kind: Kind, field: JSONObject): Any? = when (kind) {
        Kind.SWITCH -> field.opt("booleanValue") as? Boolean
        Kind.NUMBER -> field.text("integerValue")?.toIntOrNull()
        Kind.WORDS -> field.opt("stringValue") as? String
        Kind.SET -> field.optJSONObject("arrayValue")?.let { list -> list.optJSONArray("values")?.objects().orEmpty().mapNotNull { it.opt("stringValue") as? String }.toSet() }
    }

    /** What goes to the database ([out]) and what comes here ([into]); null takes a setting away. [both] is how it is then in both places. */
    internal class Merged(val out: Map<String, String?>, val into: Map<String, String?>, val both: Map<String, String>)

    /** [last] is how both were the last time; null when this TV was never here before. */
    internal fun merge(here: Map<String, String>, there: Map<String, String>, last: Map<String, String>?): Merged {
        val out = linkedMapOf<String, String?>()
        val into = linkedMapOf<String, String?>()
        for (name in here.keys + there.keys) {
            val a = here[name]
            val b = there[name]
            if (a == b) continue
            val goes = if (last == null) b == null else a != last[name]
            if (goes) out[name] = a else into[name] = b
        }
        return Merged(out, into, (here - into.keys) + into.mapNotNull { (name, value) -> value?.let { name to it } })
    }

    /** [group] here against its [fields] in the database, with what comes here already in its place. */
    internal fun take(group: Group, fields: JSONObject, last: Map<String, String>?): Merged {
        val kept = HashMap<SharedPreferences, Map<String, *>>()
        val odd = HashSet<String>() // something else is there under this name: better left alone
        val there = linkedMapOf<String, String>()
        for (name in fields.keys()) {
            val place = group.place(name) ?: continue
            val value = fields.optJSONObject(name)?.let { read(place.kind, it) }?.let { written(place.kind, it) }
            if (value == null) odd += name else there[name] = value
        }
        val here = group.names().filter { it !in odd }.mapNotNull { name ->
            val place = group.place(name) ?: return@mapNotNull null
            written(place.kind, kept.getOrPut(place.prefs) { place.prefs.all }[place.key])?.let { name to it }
        }.toMap()
        val merged = merge(here, there, last)
        merged.into.entries.groupBy { group.place(it.key)!!.prefs }.forEach { (prefs, entries) ->
            val edit = prefs.edit()
            for ((name, value) in entries) {
                val place = group.place(name)!!
                when (val v = value?.let { read(place.kind, JSONObject(it)) }) {
                    is Boolean -> edit.putBoolean(place.key, v)
                    is Int -> edit.putInt(place.key, v)
                    is String -> edit.putString(place.key, v)
                    is Set<*> -> edit.putStringSet(place.key, v.mapTo(HashSet()) { it.toString() })
                    else -> edit.remove(place.key)
                }
            }
            edit.apply()
        }
        return merged
    }

    /** The write that brings [out] to a document, and touches none of its other fields. */
    internal fun write(document: String, out: Map<String, String?>, more: JSONObject?): JSONObject {
        val fields = more?.let { JSONObject(it.toString()) } ?: JSONObject()
        fields.put(CHANGED, words(Library.now()))
        out.forEach { (name, value) -> if (value != null) fields.put(name, JSONObject(value)) }
        val names = fields.keys().asSequence().toSet() + out.keys
        return JSONObject().put("update", JSONObject().put("name", document).put("fields", fields))
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray(names.map { "`" + it.replace("\\", "\\\\").replace("`", "\\`") + "`" })))
    }
}
