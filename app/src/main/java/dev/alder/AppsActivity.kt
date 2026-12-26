package dev.alder

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
import android.provider.Settings.ACTION_DISPLAY_SETTINGS
import android.provider.Settings.ACTION_SETTINGS
import android.provider.Settings.ACTION_SOUND_SETTINGS
import android.provider.Settings.ACTION_WIFI_SETTINGS
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/** The apps on this TV, the Play Store among them, and shortcuts to the TV's settings. */
class AppsActivity : Screen() {
    private class App(val name: String, val screen: ComponentName, val stockHome: Boolean = false) {
        val id: String get() = screen.packageName
    }

    private lateinit var grid: LinearLayout
    private lateinit var quick: LinearLayout
    private var shown: List<String> = emptyList()
    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        quick = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
        grid = column(Gravity.START)
        val page = column(Gravity.START, text(R.string.apps, SERIF_TITLE, serif = true), quick.marginTop(14), grid.marginTop(18)).apply {
            setPadding(dp(PAD), dp(28), dp(PAD), dp(36))
            clipToPadding = false
        }
        setWindowed(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            addView(page)
        })
        quickRow()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun quickRow() {
        fun add(words: Int, icon: Int, open: () -> Unit) = quick.addView(chip(words).apply {
            compoundDrawablePadding = dp(6)
            setCompoundDrawablesRelative(getDrawable(icon)?.mutate()?.apply { setBounds(0, 0, dp(16), dp(16)); setTint(TEXT) }, null, null, null)
            setOnClickListener { open() }
        }, wrap().apply { if (quick.childCount > 0) marginStart = dp(8) })

        add(R.string.quick_settings, R.drawable.ic_settings) {
            // The panel covers this page when it opens; still in front after a moment means that it didn't.
            if (!Launcher.openQuickSettings(this)) toast(R.string.quick_settings_none)
            else quick.postDelayed({ if (!isDestroyed && hasWindowFocus()) toast(R.string.quick_settings_none) }, 2_500)
        }
        for ((words, icon, action) in listOf(
            Triple(R.string.quick_wifi, R.drawable.ic_wifi, ACTION_WIFI_SETTINGS),
            Triple(R.string.quick_bluetooth, R.drawable.ic_bluetooth, ACTION_BLUETOOTH_SETTINGS),
            Triple(R.string.quick_sound, R.drawable.ic_sound, ACTION_SOUND_SETTINGS),
            Triple(R.string.quick_display, R.drawable.ic_tv, ACTION_DISPLAY_SETTINGS),
            Triple(R.string.quick_all, R.drawable.ic_settings, ACTION_SETTINGS),
        )) if (Intent(action).resolveActivity(packageManager) != null) add(words, icon) { open(Intent(action)) }
    }

    private fun load() = background({ installed() }) { r ->
        val apps = frontFirst(r.getOrNull() ?: return@background, front()) { it.id }
        val now = apps.map { it.screen.flattenToString() }
        if (now != shown) { shown = now; draw(apps) }
    }

    /** TV apps, then apps the viewer installed that were made for phones, each by name. The TV's own home screen is last. */
    private fun installed(): List<App> {
        val tv = launchable(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val names = tv.map { it.activityInfo.packageName }.toSet() + packageName
        val phone = launchable(Intent.CATEGORY_LAUNCHER).filter {
            it.activityInfo.packageName !in names && it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0
        }
        val homes = Launcher.stockHomes(this)
        fun List<ResolveInfo>.apps() = map {
            App(it.loadLabel(packageManager).toString(), ComponentName(it.activityInfo.packageName, it.activityInfo.name))
        }.filter { it.id != packageName }.distinctBy { it.screen }.sortedBy { it.name.lowercase() }
        val stock = homes.distinctBy { it.packageName }.mapNotNull { home ->
            runCatching { packageManager.getApplicationInfo(home.packageName, 0).loadLabel(packageManager).toString() }.getOrNull()
                ?.let { App(it, home, stockHome = true) }
        }
        return tv.apps() + phone.apps() + stock
    }

    @Suppress("DEPRECATION")
    private fun launchable(category: String): List<ResolveInfo> =
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)

    private fun draw(apps: List<App>) {
        val keep = grid.focusedChild != null
        grid.removeAllViews()
        val width = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt() - 2 * PAD
        val across = ((width + GAP) / (TILE_W + GAP)).coerceAtLeast(1)
        apps.chunked(across).forEach { line ->
            val row = LinearLayout(this).apply { clipChildren = false }
            line.forEachIndexed { i, app ->
                row.addView(tile(app), LinearLayout.LayoutParams(dp(TILE_W), -2).apply { if (i > 0) marginStart = dp(GAP) })
            }
            grid.addView(row, wrap().apply { bottomMargin = dp(14) })
        }
        if (keep || quick.focusedChild == null) (grid.getChildAt(0) as? LinearLayout)?.getChildAt(0)?.requestFocus()
    }

    private fun tile(app: App): View {
        val picture = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val face = FrameLayout(this).apply {
            background = rounded(GLASS, TILE_RADIUS)
            clipToOutline = true
            addView(picture, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        val name = text(app.name, SMALL, color = TEXT_2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        background({ art(app) }) { r ->
            val (drawable, wide) = r.getOrNull() ?: return@background
            picture.setImageDrawable(drawable)
            if (!wide) {
                picture.scaleType = ImageView.ScaleType.FIT_CENTER
                picture.layoutParams = FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER)
            }
        }
        return column(Gravity.START).apply {
            addView(face, LinearLayout.LayoutParams(-1, dp(TILE_H)))
            addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            isFocusable = true
            contentDescription = app.name
            setOnFocusChangeListener { v, has ->
                v.lift(has)
                name.setTextColor(if (has) TEXT else TEXT_2)
                face.background = rounded(if (has) GLASS_FOCUSED else GLASS, TILE_RADIUS)
            }
            setOnClickListener { start(app) }
            setOnLongClickListener { menu(app); true }
        }
    }

    /** The app's banner, or its icon; true for a banner. */
    private fun art(app: App): Pair<Drawable, Boolean> {
        val pm = packageManager
        val banner = runCatching { pm.getActivityBanner(app.screen) }.getOrNull() ?: runCatching { pm.getApplicationBanner(app.id) }.getOrNull()
        return if (banner != null) banner to true else pm.getApplicationIcon(app.id) to false
    }

    private fun start(app: App) {
        if (app.stockHome) HomeService.stockAllowed = true
        open(Intent(Intent.ACTION_MAIN).setComponent(app.screen))
    }

    private fun open(intent: Intent) {
        if (runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) toast(R.string.apps_failed)
    }

    private fun menu(app: App) = choose(app.name, listOf(getString(R.string.apps_move_front), getString(R.string.apps_info))) { i ->
        if (i == 0) {
            prefs.edit().putString("front", (listOf(app.id) + front().filter { it != app.id }).joinToString("\n")).apply()
            load()
        } else open(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.id}")))
    }

    private fun front() = prefs.getString("front", null)?.split("\n").orEmpty()

    private companion object {
        const val TILE_W = 160
        const val TILE_H = 90
        const val GAP = 16
    }
}
