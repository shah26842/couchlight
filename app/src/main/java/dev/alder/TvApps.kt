package dev.alder

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_SETTINGS

/**
 * The apps the viewer installed on this TV, in the viewer's own order, then the TV's own home screen; and what stands
 * after them: the Play Store ("Add apps"), quick settings and the TV's settings. Apps that came with the TV aren't
 * listed. Home shows them beside the clock ([AppDial]), or in a row of their own in the classic view ([AppsRow]).
 */
internal class TvApps(private val screen: Screen) {
    class App(val name: String, val screen: ComponentName, val stockHome: Boolean = false) {
        val id: String get() = screen.packageName
    }

    class Action(val words: Int, val icon: Int, val open: () -> Unit)

    private val prefs = screen.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    val actions = listOf(
        Action(R.string.apps_add, R.drawable.ic_add) { open(store()) },
        Action(R.string.apps_settings, R.drawable.ic_settings) { open(Intent(ACTION_SETTINGS)) },
        Action(R.string.quick_settings, R.drawable.ic_tune) {
            // The panel covers this page when it opens; still in front after a moment means that it didn't.
            if (!Launcher.openQuickSettings(screen)) screen.toast(R.string.quick_settings_none)
            else screen.window.decorView.postDelayed({ if (!screen.isDestroyed && screen.hasWindowFocus()) screen.toast(R.string.quick_settings_none) }, 2_500)
        },
    )

    /** Everything there is now, in order: one may have been installed or removed since. Takes a moment. */
    fun list(): List<App> = inOrder(installed(), prefs.getString("front", null)?.split("\n").orEmpty()) { it.id }

    fun keepOrder(apps: List<App>) = prefs.edit().putString("front", apps.joinToString("\n") { it.id }).apply()

    /** What the viewer installed, by name, then the TV's own home screen. */
    private fun installed(): List<App> {
        val pm = screen.packageManager
        val own = (launchable(Intent.CATEGORY_LEANBACK_LAUNCHER) + launchable(Intent.CATEGORY_LAUNCHER)) // a TV app's TV screen first
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != screen.packageName && it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
            .map { App(it.loadLabel(pm).toString(), ComponentName(it.activityInfo.packageName, it.activityInfo.name)) }
            .sortedBy { it.name.lowercase() }
        val stock = Launcher.stockHomes(screen).distinctBy { it.packageName }.filter { home -> own.none { it.id == home.packageName } }.mapNotNull { home ->
            runCatching { pm.getApplicationInfo(home.packageName, 0).loadLabel(pm).toString() }.getOrNull()?.takeUnless(::isSetup)?.let { App(it, home, stockHome = true) }
        }
        return own + stock
    }

    @Suppress("DEPRECATION")
    private fun launchable(category: String): List<ResolveInfo> =
        screen.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)

    fun icon(app: App): Drawable = screen.packageManager.let { if (app.stockHome) it.getApplicationIcon(app.id) else it.getActivityIcon(app.screen) }

    /** A small copy of the app's icon, to take its colour from. */
    fun pixels(app: App): IntArray? {
        val small = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        icon(app).apply { setBounds(0, 0, 64, 64) }.draw(Canvas(small))
        return samplePixels(small, 32, 32)
    }

    /** The app's icon to fill a circle of [size] pixels: a modern one from edge to edge, an older one smaller, on the plain circle. */
    fun circle(app: App, size: Int): Bitmap {
        val icon = icon(app)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        var round = false
        if (Build.VERSION.SDK_INT >= 26 && icon is AdaptiveIconDrawable) {
            round = true
            val beyond = (size * AdaptiveIconDrawable.getExtraInsetFraction()).toInt() // its layers are larger than what shows
            for (layer in listOfNotNull(icon.background, icon.foreground)) {
                layer.setBounds(-beyond, -beyond, size + beyond, size + beyond)
                layer.draw(canvas)
            }
        } else {
            val inset = (size * 0.19f).toInt()
            icon.setBounds(inset, inset, size - inset, size - inset)
            icon.draw(canvas)
        }
        if (!round) return out
        // Cut out with a shader, which keeps the edge smooth.
        val cut = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(out, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(cut).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return cut
    }

    fun start(app: App) {
        if (app.stockHome) HomeService.stockAllowed = true
        open(Intent(Intent.ACTION_MAIN).setComponent(app.screen))
    }

    private fun store() = screen.packageManager.let { it.getLeanbackLaunchIntentForPackage(STORE) ?: it.getLaunchIntentForPackage(STORE) }
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://apps"))

    private fun open(intent: Intent) {
        if (runCatching { screen.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) screen.toast(R.string.apps_failed)
    }

    /**
     * Holding OK on [app], which is number [at] of [count]: its place, and the TV's page about it. [move] gets where to
     * and the choice that was taken: opened again with that as its [focus], moving it several places is OK, OK, OK.
     */
    fun menu(app: App, at: Int, count: Int, focus: Int = R.string.apps_move_left, move: (by: Int, choice: Int) -> Unit) {
        val choices = listOfNotNull(R.string.apps_move_left.takeIf { at > 0 }, R.string.apps_move_right.takeIf { at in 0 until count - 1 }, R.string.apps_info)
        screen.choose(app.name, choices.map(screen::getString), focus = choices.indexOf(focus).coerceAtLeast(0)) { i ->
            if (choices[i] == R.string.apps_info) open(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.id}")))
            else move(if (choices[i] == R.string.apps_move_left) -1 else 1, choices[i])
        }
    }

    private companion object { const val STORE = "com.android.vending" }
}
