package dev.alder

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_SETTINGS
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * The row above Home's first one: the apps the viewer installed on this TV, in circles, then the TV's own home screen,
 * the Play Store ("Add apps"), quick settings and the TV's settings. Apps that came with the TV aren't listed.
 */
@SuppressLint("ViewConstructor")
internal class AppsRow(private val screen: Screen) : LinearLayout(screen) {
    private class App(val name: String, val screen: ComponentName, val stockHome: Boolean = false) {
        val id: String get() = screen.packageName
    }

    private val prefs = screen.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val strip = LinearLayout(screen).apply { clipChildren = false; clipToPadding = false }
    private val rail = object : HorizontalScrollView(screen) {
        // [show] moves the row; Android's own scroll stops as soon as the circle in use is just in view.
        override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0
    }.apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        addView(strip)
    }
    private var shown: List<App> = emptyList()
    private var last: View? = null // where the remote last was in the row

    init {
        orientation = VERTICAL
        addView(screen.text(R.string.apps, Screen.BODY, bold = true).onArt(),
            LayoutParams(-2, -2).apply { marginStart = screen.dp(SideMenu.EDGE) })
        strip.setPadding(screen.dp(ROOM), screen.dp(SPACE - (RING_D - CIRCLE) / 2), screen.dp(Screen.PAD), screen.dp(SPACE))
        // Circles that scroll away stop short of the menu.
        addView(rail, LayoutParams(-1, -2).apply { marginStart = screen.dp(SideMenu.EDGE - ROOM) - (screen.dp(TILE_W) - screen.dp(RING_D)) / 2 })
        draw(emptyList())
    }

    /** Lists the apps again: one may have been installed or removed since. */
    fun load() = screen.background({ installed() }) { r ->
        val apps = inOrder(r.getOrNull() ?: return@background, order()) { it.id }
        if (apps.map { it.screen } != shown.map { it.screen }) { shown = apps; draw(apps) }
    }

    /** Puts the remote where it last was in the row, first on the first circle. */
    fun enter() = (last?.takeIf { it.parent === strip } ?: strip.getChildAt(0))?.requestFocus() == true

    /** Left and Right along the row; false at its left end, where the menu is next. */
    fun onKey(event: KeyEvent): Boolean {
        val at = strip.indexOfChild(strip.focusedChild ?: return false)
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return false
        }
        if (event.action != KeyEvent.ACTION_DOWN || at + step < 0) return false
        strip.getChildAt(at + step)?.requestFocus()
        return true
    }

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

    private fun draw(apps: List<App>) {
        val old = strip.childCount
        val keep = strip.focusedChild?.tag
        last = null
        apps.forEach { app ->
            val picture = ImageView(screen)
            val tile = add(app.id, app.name, picture, { backdrop(app) }) { start(app) }
            tile.setOnLongClickListener { menu(app, tile); true }
            screen.background({ circle(app) }) { r -> r.getOrNull()?.let(picture::setImageBitmap) }
        }
        action(R.string.apps_add, R.drawable.ic_add) { open(store()) }
        action(R.string.quick_settings, R.drawable.ic_tune) {
            // The panel covers this page when it opens; still in front after a moment means that it didn't.
            if (!Launcher.openQuickSettings(screen)) screen.toast(R.string.quick_settings_none)
            else postDelayed({ if (!screen.isDestroyed && screen.hasWindowFocus()) screen.toast(R.string.quick_settings_none) }, 2_500)
        }
        action(R.string.apps_settings, R.drawable.ic_settings) { open(Intent(ACTION_SETTINGS)) }
        // The old circles go last: without the one in use, the remote would jump to the rows below.
        if (keep != null) ((old until strip.childCount).map(strip::getChildAt).firstOrNull { it.tag == keep } ?: strip.getChildAt(old)).requestFocus()
        strip.removeViews(0, old)
    }

    private fun action(words: Int, icon: Int, open: () -> Unit) {
        val picture = ImageView(screen).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val room = screen.dp((CIRCLE - 28) / 2)
            setPadding(room, room, room, room)
            setImageDrawable(screen.getDrawable(icon)?.mutate()?.apply { setTint(Screen.TEXT) })
        }
        add(words, screen.getString(words), picture, { backdrop(icon) }, open)
    }

    /** A circle with its name below; a thin ring and a brighter name follow the remote. */
    private fun add(key: Any, title: String, picture: ImageView, backdrop: () -> Bitmap, open: () -> Unit): View {
        val name = screen.text(title, Screen.SMALL, color = Screen.TEXT_2).onArt().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        picture.background = oval(FACE)
        val face = FrameLayout(screen).apply { addView(picture, FrameLayout.LayoutParams(screen.dp(CIRCLE), screen.dp(CIRCLE), Gravity.CENTER)) }
        val tile = LinearLayout(screen).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            tag = key
            addView(face, LayoutParams(screen.dp(RING_D), screen.dp(RING_D)))
            addView(name, LayoutParams(-1, -2).apply { topMargin = screen.dp(7) })
            isFocusable = true
            contentDescription = title
            setOnFocusChangeListener { v, has ->
                face.animate().scaleX(if (has) GROW else 1f).scaleY(if (has) GROW else 1f).setDuration(Screen.FOCUS_MS).start()
                face.background = if (has) oval(0).apply { setStroke(screen.dp(2), Screen.TEXT) } else null
                name.setTextColor(if (has) Screen.TEXT else Screen.TEXT_2)
                if (has) { last = v; show(v); ask(backdrop) }
            }
            setOnClickListener { open() }
        }
        strip.addView(tile, LayoutParams(screen.dp(TILE_W), -2).apply { marginEnd = screen.dp(GAP) })
        return tile
    }

    /** Scrolls so that half of the next circle stays in view on either side. */
    private fun show(tile: View) {
        if (!tile.isLaidOut || strip.isLayoutRequested) return onceLaidOut { if (tile.isFocused) show(tile) }
        val more = screen.dp(TILE_W) / 2
        val from = tile.right + more - rail.width
        val to = tile.left - more
        rail.smoothScrollTo(rail.scrollX.coerceIn(minOf(from, to), maxOf(from, to)).coerceIn(0, (strip.width - rail.width).coerceAtLeast(0)), 0)
    }

    private fun onceLaidOut(then: () -> Unit) = strip.addOnLayoutChangeListener(object : OnLayoutChangeListener {
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            v.removeOnLayoutChangeListener(this)
            v.post(then)
        }
    })

    private fun oval(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    /** The app's icon to fill the circle: a modern one from edge to edge, an older one smaller, on the plain circle. */
    private fun circle(app: App): Bitmap {
        val icon = icon(app)
        val size = screen.dp(CIRCLE)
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

    private fun icon(app: App): Drawable = screen.packageManager.let { if (app.stockHome) it.getApplicationIcon(app.id) else it.getActivityIcon(app.screen) }

    // ---------- behind the row ----------

    /** Gets the picture that goes with the circle the remote rests on. */
    var onBackdrop: (Bitmap) -> Unit = {}
    private var asked = 0

    private fun ask(paint: () -> Bitmap) {
        val mine = ++asked
        // Passing over a circle paints nothing.
        postDelayed({ if (mine == asked) screen.background(paint) { r -> if (mine == asked) r.getOrNull()?.let(onBackdrop) } }, REST_MS)
    }

    /** The app's icon in place of a film's picture: its own background fills the corner, its sign stands large in it. */
    private fun backdrop(app: App): Bitmap {
        val pm = screen.packageManager
        // The largest version the app has: the usual one is made for a small tile.
        val icon = runCatching {
            val info = pm.getActivityInfo(app.screen, 0)
            val id = if (app.stockHome) info.applicationInfo.icon else info.iconResource
            pm.getResourcesForApplication(info.applicationInfo).getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull() ?: icon(app)
        return if (Build.VERSION.SDK_INT >= 26 && icon is AdaptiveIconDrawable) paint(icon.background, icon.foreground, LAYER)
        else paint(null, icon, SIGN)
    }

    private fun backdrop(icon: Int): Bitmap =
        paint(ColorDrawable(FACE), checkNotNull(screen.getDrawable(icon)).mutate().apply { setTint(Screen.TEXT); alpha = 0x40 }, SIGN)

    private fun paint(back: Drawable?, sign: Drawable?, signDp: Int): Bitmap {
        val metrics = screen.resources.displayMetrics
        val w = (metrics.widthPixels * SceneArt.CORNER_W).toInt()
        val h = w * 9 / 16
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val x = (w * SIGN_X).toInt()
        val y = (h * SIGN_Y).toInt()
        fun Drawable.at(x: Int, y: Int, size: Int) { setBounds(x - size / 2, y - size / 2, x + size / 2, y + size / 2); draw(canvas) }
        if (back != null) {
            back.at(w / 2, h / 2, w)
            // A white background would light up half the room.
            val light = samplePixels(out, 16, 9)?.map { 0.3 * Color.red(it) + 0.59 * Color.green(it) + 0.11 * Color.blue(it) }?.average()?.div(255)?.toFloat() ?: 0f
            canvas.drawColor(((0.15f + 0.45f * light) * 255).toInt() shl 24)
        } else sign?.at(w / 2, h / 2, h) // an older icon has none: its colour, below, is taken from the icon itself
        if (back == null) canvas.drawColor(lighter(samplePixels(out, 32, 18)?.let(::sceneColor) ?: Screen.BASE))
        sign?.at(x, y, screen.dp(signDp))
        return SceneArt.corner(metrics.widthPixels, metrics.heightPixels).paint(out)
    }

    private fun start(app: App) {
        if (app.stockHome) HomeService.stockAllowed = true
        open(Intent(Intent.ACTION_MAIN).setComponent(app.screen))
    }

    private fun store() = screen.packageManager.let { it.getLeanbackLaunchIntentForPackage(STORE) ?: it.getLaunchIntentForPackage(STORE) }
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://apps"))

    private fun open(intent: Intent) {
        if (runCatching { screen.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) screen.toast(R.string.apps_failed)
    }

    /** Comes back after a move, on the same choice, until the app is where the viewer wants it. */
    private fun menu(app: App, tile: View, focus: Int = R.string.apps_move_left) {
        val at = shown.indexOf(app)
        val choices = listOfNotNull(R.string.apps_move_left.takeIf { at > 0 }, R.string.apps_move_right.takeIf { at in 0 until shown.lastIndex },
            R.string.apps_close.takeIf { !app.stockHome }, R.string.apps_info)
        screen.choose(app.name, choices.map(screen::getString), focus = choices.indexOf(focus).coerceAtLeast(0)) { i ->
            if (choices[i] == R.string.apps_info) return@choose info(app)
            if (choices[i] == R.string.apps_close) return@choose close(app)
            move(app, tile, if (choices[i] == R.string.apps_move_left) -1 else 1)
            postDelayed({ if (tile.isFocused && !screen.isFinishing) menu(app, tile, choices[i]) }, MOVE_MS + 120)
        }
    }

    private fun info(app: App) = open(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.id}")))

    /**
     * Since Android 14 only the TV's settings can close another app: this then opens that page and names the button.
     * Before, Android closes what the app does in the background, but not a service that it shows as running (a VPN).
     */
    private fun close(app: App) {
        if (Build.VERSION.SDK_INT >= 34) {
            info(app)
            screen.toast(screen.getString(R.string.apps_close_info, app.name))
        } else {
            val asked = runCatching { screen.getSystemService(ActivityManager::class.java).killBackgroundProcesses(app.id) }.isSuccess
            screen.toast(if (asked) screen.getString(R.string.apps_closed, app.name) else screen.getString(R.string.apps_failed))
        }
    }

    /** Swaps the app with its neighbour. Only the neighbour leaves the row for a moment, so the remote stays on the app. */
    private fun move(app: App, tile: View, by: Int) {
        val at = shown.indexOf(app)
        val other = strip.getChildAt(at + by) ?: return
        if (at < 0 || at + by !in shown.indices || strip.getChildAt(at) !== tile) return
        shown = shown.toMutableList().apply { add(at + by, removeAt(at)) }
        prefs.edit().putString("front", shown.joinToString("\n") { it.id }).apply()
        strip.removeView(other)
        strip.addView(other, at)
        val step = by * screen.dp(TILE_W + GAP).toFloat()
        for ((view, from) in listOf(tile to -step, other to step)) {
            view.translationX = from
            view.animate().translationX(0f).setDuration(MOVE_MS).start()
        }
        show(tile)
    }

    private fun order() = prefs.getString("front", null)?.split("\n").orEmpty()

    private fun lighter(color: Int) = Color.rgb(Color.red(color) * 2, Color.green(color) * 2, Color.blue(color) * 2)

    private companion object {
        const val STORE = "com.android.vending"
        const val CIRCLE = 72 // dp
        const val RING_D = CIRCLE + 8 // the ring's, around a little air
        const val TILE_W = 98 // eight across, as wide as the names need
        const val GAP = 10
        const val SPACE = MainActivity.ROW_TOP_ROOM // above the circles and below their names, as between a row's name and its cards
        const val ROOM = 10 // for a circle's growth
        const val GROW = 1.08f
        const val FACE = 0xFF2C211B.toInt()
        const val MOVE_MS = 200L
        const val REST_MS = 120L
        // The sign behind the row: where its middle is in the picture's corner, and how large.
        const val SIGN_X = 0.62f
        const val SIGN_Y = 0.29f
        const val SIGN = 140 // dp
        const val LAYER = 290 // a modern icon's layer has much air around the sign
    }
}
