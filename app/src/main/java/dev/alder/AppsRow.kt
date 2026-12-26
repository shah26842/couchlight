package dev.alder

import android.animation.ValueAnimator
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
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_SETTINGS
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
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

        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            fadeUnderMenu()
        }
    }.apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        addView(strip)
    }
    private var shown: List<App> = emptyList()
    private var last: View? = null // where the remote last was in the row
    private val step = screen.dp(TILE_W) + screen.dp(GAP)
    private var glide: ValueAnimator? = null
    private var held = false // Left or Right is held down

    init {
        orientation = VERTICAL
        addView(screen.text(R.string.apps, Screen.BODY, bold = true).onArt(),
            LayoutParams(-2, -2).apply { marginStart = screen.dp(SideMenu.EDGE) })
        val start = screen.dp(SideMenu.EDGE) - (screen.dp(TILE_W) - screen.dp(RING_D)) / 2 // the first ring starts below the row's name
        val width = screen.resources.displayMetrics.widthPixels
        // The row ends on a whole circle, so the last ones stand where the others did.
        val end = width - start - (width - start) / step * step
        strip.setPadding(start, screen.dp(SPACE - (RING_D - CIRCLE) / 2), end, screen.dp(SPACE))
        addView(rail, LayoutParams(-1, -2))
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
        val by = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return false
        }
        if (event.action != KeyEvent.ACTION_DOWN || at + by < 0) return false
        held = event.repeatCount > 0
        strip.getChildAt(at + by)?.requestFocus()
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
        add(words, screen.getString(words), picture, { backdrop(intArrayOf(FACE)) }, open)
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

    /** As in the rows below: the circle in use stays at the left and the row moves under it, until its end is in view. */
    private fun show(tile: View) {
        if (!tile.isLaidOut || strip.isLayoutRequested) return onceLaidOut { if (tile.isFocused) show(tile) }
        val to = railTargetScroll(strip.indexOfChild(tile), step, strip.width, rail.width)
        glide?.cancel()
        glide = ValueAnimator.ofInt(rail.scrollX, to).setDuration(rowGlideDuration(held, false, ViewConfiguration.getKeyRepeatDelay().toLong())).apply {
            interpolator = if (held) LinearInterpolator() else DecelerateInterpolator()
            addUpdateListener { rail.scrollTo(it.animatedValue as Int, 0); fadeUnderMenu() }
            start()
        }
    }

    /** A circle that moves in under the menu stays as a hint of itself, without its name, so the menu's icons read well. */
    private fun fadeUnderMenu() {
        for (i in 0 until strip.childCount) {
            val tile = strip.getChildAt(i) as LinearLayout
            val under = ((strip.paddingLeft - (tile.left - rail.scrollX)) / step.toFloat()).coerceIn(0f, 1f)
            tile.getChildAt(0).alpha = 1 - under * (1 - UNDER_MENU)
            tile.getChildAt(1).alpha = 1 - under
        }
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

    /** Only the colour of the app's icon, where a film has its picture: the icon itself would be there twice. */
    private fun backdrop(app: App): Bitmap {
        val small = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        icon(app).apply { setBounds(0, 0, 64, 64) }.draw(Canvas(small))
        return backdrop(checkNotNull(samplePixels(small, 32, 32)))
    }

    private fun backdrop(pixels: IntArray): Bitmap {
        val glow = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        glow.eraseColor(sceneColor(pixels, GLOW_SATURATION, GLOW_LIGHTNESS))
        val metrics = screen.resources.displayMetrics
        return SceneArt.corner(metrics.widthPixels, metrics.heightPixels).paint(glow)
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
        val way = by * step.toFloat()
        held = false
        for ((view, from) in listOf(tile to -way, other to way)) {
            view.translationX = from
            view.animate().translationX(0f).setDuration(MOVE_MS).start()
        }
        show(tile)
    }

    private fun order() = prefs.getString("front", null)?.split("\n").orEmpty()

    private companion object {
        const val STORE = "com.android.vending"
        const val CIRCLE = 72 // dp
        const val RING_D = CIRCLE + 8 // the ring's, around a little air
        const val TILE_W = 98 // eight across, as wide as the names need
        const val GAP = 10
        const val SPACE = MainActivity.ROW_TOP_ROOM + 12 // above the circles and below their names: more air than in a row of cards
        const val GROW = 1.08f
        const val FACE = 0xFF2C211B.toInt()
        const val MOVE_MS = 200L
        const val REST_MS = 120L
        const val UNDER_MENU = 0.3f
        const val GLOW_SATURATION = 0.7f // strong enough to know the app by, dark enough for a dark room
        const val GLOW_LIGHTNESS = 0.3f
    }
}
