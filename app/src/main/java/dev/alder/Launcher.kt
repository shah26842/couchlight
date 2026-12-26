package dev.alder

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Couchlight as this TV's home screen: Settings › Home button. Off until the viewer turns it on. */
internal object Launcher {
    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private fun entry(c: Context) = ComponentName(c, HomeActivity::class.java)

    fun isOn(c: Context) = prefs(c).getBoolean("on", false)

    /** Also offers Couchlight as a home app to Android itself; TVs that let the viewer choose one then list it. */
    fun set(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).apply()
        c.packageManager.setComponentEnabledSetting(entry(c),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP)
        if (!on) HomeService.running?.disableSelf()
    }

    /** The Home screens that exist now; only touched on the main thread. */
    val openHomes = mutableSetOf<Activity>()

    /** Home as it stands when the app is open; else from the start, so a profile's PIN is still asked for. */
    fun openHome(c: Context) {
        val open = openHomes.any { !it.isFinishing }
        val home = if (open) Intent(c, MainActivity::class.java).putExtra("page", "Home").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else Intent(c, ProfilesActivity::class.java)
        c.startActivity(home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    /** The TV's own home screens. Android's stand-in while it starts up isn't one. */
    @Suppress("DEPRECATION")
    fun stockHomes(c: Context): List<ComponentName> = c.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        .map { it.activityInfo }
        .filter { it.packageName != c.packageName && !it.name.endsWith("FallbackHome") }
        .map { ComponentName(it.packageName, it.targetActivity ?: it.name) }

    /**
     * The TV's quick settings panel, or null. Android has no public way to it, so this looks for one that the TV's own
     * home app leaves open to others, then for the one in Android's own TV settings.
     */
    @Suppress("DEPRECATION")
    fun quickSettings(c: Context): Intent? {
        val pm = c.packageManager
        val panel = stockHomes(c).map { it.packageName }.distinct().firstNotNullOfOrNull { name ->
            runCatching { pm.getPackageInfo(name, PackageManager.GET_ACTIVITIES).activities }.getOrNull().orEmpty()
                .firstOrNull { it.exported && it.enabled && it.permission == null && isPanelName(it.name) }
                ?.let { Intent().setClassName(name, it.name) }
        }
        return panel ?: Intent("com.android.tv.QUICK_SETTINGS").takeIf { it.resolveActivity(pm) != null }
    }

    internal fun isPanelName(activity: String) =
        Regex("dashboard|quick_?settings|side_?panel", RegexOption.IGNORE_CASE).containsMatchIn(activity.substringAfterLast('.'))

    /** Opens the TV's quick settings; false when this TV has none that another app may open. */
    fun openQuickSettings(c: Context): Boolean {
        val opened = quickSettings(c)?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess } ?: false
        return opened || HomeService.running?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) == true
    }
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

/**
 * Google TV keeps its own home screen even when another is installed. Android lets an accessibility service that the
 * viewer turned on see the Home button and which screen opens, so this answers Home with Couchlight and comes back in
 * front when the TV's own home screen shows up (after starting or waking). It can't read what is on the screen.
 */
class HomeService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val returns = Returns()
    private var homes: Set<ComponentName> = emptySet()
    private var held = false
    private val hold = Runnable {
        held = true
        if (!Launcher.openQuickSettings(this)) open(Intent(this, AppsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onServiceConnected() {
        running = this
        homes = Launcher.stockHomes(this).toSet()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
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
        /** The viewer opened the TV's own home screen from Apps: leave it until they press Home or open another app. */
        var stockAllowed = false
    }
}

/** [names] with the ones the viewer moved to the front first, latest first; the rest keep their order. */
internal fun <T> frontFirst(names: List<T>, front: List<String>, id: (T) -> String): List<T> {
    val place = front.withIndex().associate { it.value to it.index }
    return names.sortedBy { place[id(it)] ?: Int.MAX_VALUE }
}
