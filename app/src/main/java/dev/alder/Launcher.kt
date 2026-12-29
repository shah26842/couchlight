package dev.alder

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Couchlight as this TV's home screen: Settings › Home button. Off until the viewer turns it on. */
internal object Launcher {
    private const val ARRIVE_MS = 1_500L
    const val HOME_PRESSED = "homePressed" // on the intent for MainActivity: it came from the Home button
    const val SEARCH = "search" // on the way to MainActivity: it opens Search on top
    const val TALK = "talk" // for SearchActivity: start the microphone

    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private fun entry(c: Context) = ComponentName(c, HomeActivity::class.java)

    fun isOn(c: Context) = prefs(c).getBoolean("on", false)

    /** Also offers Couchlight as a home app to Android itself; TVs that let the viewer choose one then list it. */
    fun set(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).apply()
        c.packageManager.setComponentEnabledSetting(entry(c),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP)
        if (!on && searchKey(c) == null) HomeService.running?.disableSelf()
    }

    /** The remote's button that opens Search from any app, when the viewer chose one. */
    fun searchKey(c: Context) = prefs(c).getString("searchKey", null)?.let(RemoteKey::parse)

    fun setSearchKey(c: Context, key: RemoteKey?) {
        prefs(c).edit().putString("searchKey", key?.toString()).apply()
        if (key == null && !isOn(c)) HomeService.running?.disableSelf()
    }

    /** Opens Search over whatever is on the TV and starts the microphone, or only does that when it's pressed again there ([Settings.searchTalks]). A profile's PIN is still asked for. */
    fun openSearch(c: Context) {
        val open = openHomes.any { !it.isFinishing }
        c.startActivity((if (open) Intent(c, SearchActivity::class.java).putExtra(TALK, top is SearchActivity || Settings.searchTalks(c)).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else Intent(c, ProfilesActivity::class.java).putExtra(SEARCH, true))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    /** The Home screens that exist now; only touched on the main thread. */
    val openHomes = mutableSetOf<Activity>()

    private var started = 0 // Couchlight's screens that are up: more than none means it is in front
    val inFront get() = started > 0
    private var top: Activity? = null // the screen that has the remote
    private var arrivals = 0 // how often it came to the front

    fun watch(app: Application) = app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) { if (started++ == 0) arrivals++ }
        override fun onActivityStopped(activity: Activity) { started-- }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityResumed(activity: Activity) { top = activity }
        override fun onActivityPaused(activity: Activity) { if (top === activity) top = null }
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    })

    /**
     * The Home button. From another app it brings Couchlight back as it was left, on the same screen and title. In
     * Couchlight it goes to Home's first title. When the app isn't open it starts from the beginning, so a profile's PIN
     * is still asked for.
     */
    fun openHome(c: Context) {
        val home = openHomes.firstOrNull { !it.isFinishing }
        if (home == null || inFront || !bringBack(c, home)) start(c, open = home != null, toFirst = inFront)
    }

    /** Brings [home]'s task to the front with whatever screen is on top of it; false when it can't be found. */
    @Suppress("DEPRECATION")
    private fun bringBack(c: Context, home: Activity): Boolean {
        runCatching {
            c.getSystemService(ActivityManager::class.java).appTasks.firstOrNull {
                (if (Build.VERSION.SDK_INT >= 29) it.taskInfo.taskId else it.taskInfo.id) == home.taskId
            }?.also { it.moveToFront() }
        }.getOrNull() ?: return false
        // Android doesn't say when it refuses. Then Home opens as before, but keeps its place.
        val before = arrivals
        val app = c.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({
            if (arrivals == before && !home.isFinishing) {
                android.util.Log.w("Alder", "Couchlight didn't come to the front")
                runCatching { start(app, open = true, toFirst = false) }
            }
        }, ARRIVE_MS)
        return true
    }

    private fun start(c: Context, open: Boolean, toFirst: Boolean) {
        val home = if (open && !toFirst) Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else if (open) Intent(c, MainActivity::class.java).putExtra("page", "Home").putExtra(HOME_PRESSED, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else Intent(c, ProfilesActivity::class.java)
        c.startActivity(home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    /** The TV's own home screens. Android's stand-in while it starts up isn't one, nor is the setup wizard. */
    @Suppress("DEPRECATION")
    fun stockHomes(c: Context): List<ComponentName> = c.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        .map { it.activityInfo }
        .filter { it.packageName != c.packageName && !it.name.endsWith("FallbackHome") && !isSetup(it.packageName) }
        .map { ComponentName(it.packageName, it.targetActivity ?: it.name) }

    /**
     * Opens the TV's own quick settings; false when Android refused. Google TV's panel only opens for Android itself, so
     * this asks Android for the notification panel, as the remote's gear button does: on a TV that is quick settings.
     * It can't tell whether a panel really came up.
     */
    @android.annotation.SuppressLint("WrongConstant", "PrivateApi")
    fun openQuickSettings(c: Context): Boolean = runCatching {
        val bar = checkNotNull(c.getSystemService("statusbar"))
        bar.javaClass.getMethod("expandNotificationsPanel").invoke(bar)
    }.isSuccess || HomeService.running?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) == true
}

/** What Android starts for Home once Couchlight is a home app. Shows nothing itself. */
class HomeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Launcher.openHome(this)
        finish()
    }
}

/** Stops putting Couchlight in front after [most] times within [windowMs]: if it can't start, the TV stays usable. */
internal class Returns(private val most: Int = 3, private val windowMs: Long = 15_000) {
    private val times = ArrayDeque<Long>()
    fun allow(now: Long): Boolean {
        while (times.isNotEmpty() && now - times.first() > windowMs) times.removeFirst()
        if (times.size >= most) return false
        times.addLast(now)
        return true
    }
}

/** A button on the remote. One that Android has no name for is known by its number on the remote. */
internal data class RemoteKey(val code: Int, val scan: Int) {
    override fun toString() = "$code:$scan"

    companion object {
        fun of(code: Int, scan: Int) = RemoteKey(code, if (code == KeyEvent.KEYCODE_UNKNOWN) scan else 0)
        fun parse(text: String) = text.split(':').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (code, scan) -> of(code, scan) }

        private val BUSY = setOf(
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DEL,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP, KeyEvent.KEYCODE_SOFT_SLEEP, KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_STB_POWER,
            KeyEvent.KEYCODE_AVR_POWER, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
        )

        /** Whether a button can be given to Search: not one that is needed for moving around, playing, the sound or typing. */
        fun isFree(code: Int, char: Int) = code !in BUSY && char == 0
    }
}

/**
 * Google TV keeps its own home screen even when another is installed. Android lets an accessibility service that the
 * viewer turned on see the Home button and which screen opens, so this answers Home with Couchlight and comes back in
 * front when the TV's own home screen shows up (after starting or waking). It also answers the button that the viewer
 * chose for Search. It can't read what is on the screen.
 */
class HomeService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val returns = Returns()
    private var homes: Set<ComponentName> = emptySet()
    private var held = false
    private val hold = Runnable {
        held = true
        if (!Launcher.openQuickSettings(this)) open(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onServiceConnected() {
        running = this
        homes = Launcher.stockHomes(this).toSet()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val key = RemoteKey.of(event.keyCode, event.scanCode)
        learn?.takeIf { RemoteKey.isFree(event.keyCode, event.unicodeChar) }?.let { learned ->
            if (event.action == KeyEvent.ACTION_UP) { learn = null; learned(key) } // the whole press is Settings'
            return true
        }
        if (key == Launcher.searchKey(this)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) runCatching { Launcher.openSearch(this) }
            return true
        }
        if (event.keyCode != KeyEvent.KEYCODE_HOME || !Launcher.isOn(this)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            held = false
            main.postDelayed(hold, HOLD_MS)
        } else if (event.action == KeyEvent.ACTION_UP) {
            main.removeCallbacks(hold)
            if (!held && !event.isCanceled) {
                stockAllowed = false
                goHome()
            }
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || !Launcher.isOn(this)) return
        val name = event.packageName?.toString() ?: return
        val screen = ComponentName(name, event.className?.toString() ?: return)
        if (screen in homes) {
            if (!stockAllowed && returns.allow(SystemClock.elapsedRealtime())) goHome()
        } else if (homes.none { it.packageName == name } && packageManager.getLaunchIntentForPackage(name) != null && name != packageName) {
            stockAllowed = false // the viewer went on to another app: Couchlight is home again after it
        }
    }

    private fun goHome() { runCatching { Launcher.openHome(this) } }
    private fun open(intent: Intent) { runCatching { startActivity(intent) } }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        main.removeCallbacksAndMessages(null)
        running = null
        return super.onUnbind(intent)
    }

    internal companion object {
        const val HOLD_MS = 600L
        var running: HomeService? = null
        /** Settings waits for the button that will open Search: it gets the next one that is free for it. */
        var learn: ((RemoteKey) -> Unit)? = null
        /** The viewer opened the TV's own home screen from the apps row: leave it until they press Home or open another app. */
        var stockAllowed = false
    }
}

/** The wizard of a new TV: it says it is a home screen too, so nothing else can open before it is done. */
internal fun isSetup(name: String) = listOf("setup", "provision").any { name.contains(it, ignoreCase = true) }

/** [names] in the viewer's own [order]; the ones that aren't in it yet come after, as they were. */
internal fun <T> inOrder(names: List<T>, order: List<String>, id: (T) -> String): List<T> {
    val place = order.withIndex().associate { it.value to it.index }
    return names.sortedBy { place[id(it)] ?: Int.MAX_VALUE }
}
