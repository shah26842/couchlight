package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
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

/** The row above the first one of Home's classic view: the TV's apps ([TvApps]) in circles, each with its name below. */
@SuppressLint("ViewConstructor")
internal class AppsRow(private val screen: Screen) : LinearLayout(screen) {
    private val tv = TvApps(screen)
    private val strip = LinearLayout(screen).apply { clipChildren = false; clipToPadding = false }
    private val rail = object : HorizontalScrollView(screen) {
        // [show] moves the row; Android's own scroll stops as soon as the circle in use is just in view.
        override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0

        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            tuckIn()
        }
    }.apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        addView(strip)
    }
    private var shown: List<TvApps.App> = emptyList()
    private var last: View? = null // where the remote last was in the row
    private val step = screen.dp(TILE_W) + screen.dp(GAP)
    private var glide: ValueAnimator? = null
    private var held = false // Left or Right is held down

    init {
        orientation = VERTICAL
        addView(screen.text(R.string.apps, Screen.BODY, bold = true).onArt(),
            LayoutParams(-2, -2).apply { marginStart = screen.dp(SideMenu.EDGE) })
        // Cut off at the line where the rows of titles are, so nothing shows behind the menu.
        val cut = screen.dp(SideMenu.CUT)
        val start = screen.dp(SideMenu.EDGE) - (screen.dp(TILE_W) - screen.dp(RING_D)) / 2 - cut // the first ring starts below the row's name
        val width = screen.resources.displayMetrics.widthPixels - cut
        // The row ends on a whole circle, so the last ones stand where the others did.
        val end = width - start - (width - start) / step * step
        strip.setPadding(start, screen.dp(SPACE - (RING_D - CIRCLE) / 2), end, screen.dp(SPACE))
        addView(rail, LayoutParams(-1, -2).apply { marginStart = cut })
        draw(emptyList())
    }

    /** Lists the apps again: one may have been installed or removed since. */
    fun load() = screen.background({ tv.list() }) { r ->
        val apps = r.getOrNull() ?: return@background
        if (apps.map { it.screen } != shown.map { it.screen }) { shown = apps; draw(apps) }
    }

    /** Puts the remote where it last was in the row, first on the first circle. */
    fun enter(): Boolean {
        val tile = last?.takeIf { it.parent === strip } ?: strip.getChildAt(0)?.also { glide?.cancel(); rail.scrollTo(0, 0) }
        return tile?.requestFocus() == true
    }

    /** The next [enter] starts at the first circle again. The row itself moves only then: it may still be fading out. */
    fun rewind() { last = null }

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

    private fun draw(apps: List<TvApps.App>) {
        val old = strip.childCount
        val keep = strip.focusedChild?.tag
        last = null
        apps.forEach { app ->
            val picture = ImageView(screen)
            val tile = add(app.id, app.name, picture, { backdrop(app) }) { tv.start(app) }
            tile.setOnLongClickListener { menu(app, tile); true }
            screen.background({ tv.circle(app, screen.dp(CIRCLE)) }) { r -> r.getOrNull()?.let(picture::setImageBitmap) }
        }
        tv.actions.forEach { action(it.words, it.icon, it.open) }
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
            addUpdateListener { rail.scrollTo(it.animatedValue as Int, 0); tuckIn() }
            start()
        }
    }

    /** The previous circle comes closer as it leaves, so its edge stays in view beside the menu, without its name. */
    private fun tuckIn() {
        val near = screen.dp(STRIP_END) - (screen.dp(SideMenu.EDGE) + screen.dp(RING_D + CIRCLE) / 2 - step) // from where its edge would be
        for (i in 0 until strip.childCount) {
            val tile = strip.getChildAt(i) as LinearLayout
            val under = ((strip.paddingLeft - (tile.left - rail.scrollX)) / step.toFloat()).coerceIn(0f, 1f)
            tile.getChildAt(0).translationX = under * near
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
    private fun backdrop(app: TvApps.App): Bitmap {
        val small = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        tv.icon(app).apply { setBounds(0, 0, 64, 64) }.draw(Canvas(small))
        return backdrop(checkNotNull(samplePixels(small, 32, 32)))
    }

    private fun backdrop(pixels: IntArray): Bitmap {
        val glow = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        glow.eraseColor(sceneColor(pixels, GLOW_SATURATION, GLOW_LIGHTNESS))
        val metrics = screen.resources.displayMetrics
        return SceneArt.corner(metrics.widthPixels, metrics.heightPixels).paint(glow)
    }

    /** Comes back after a move, on the same choice, until the app is where the viewer wants it. */
    private fun menu(app: TvApps.App, tile: View, focus: Int = R.string.apps_move_left): Unit =
        tv.menu(app, shown.indexOf(app), shown.size, focus) { by, choice ->
            move(app, tile, by)
            postDelayed({ if (tile.isFocused && !screen.isFinishing) menu(app, tile, choice) }, MOVE_MS + 120)
        }

    /** Swaps the app with its neighbour. Only the neighbour leaves the row for a moment, so the remote stays on the app. */
    private fun move(app: TvApps.App, tile: View, by: Int) {
        val at = shown.indexOf(app)
        val other = strip.getChildAt(at + by) ?: return
        if (at < 0 || at + by !in shown.indices || strip.getChildAt(at) !== tile) return
        shown = shown.toMutableList().apply { add(at + by, removeAt(at)) }
        tv.keepOrder(shown)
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

    private companion object {
        const val CIRCLE = 72 // dp
        const val RING_D = CIRCLE + 8 // the ring's, around a little air
        const val TILE_W = 98 // eight across, as wide as the names need
        const val GAP = 10
        const val SPACE = MainActivity.ROW_TOP_ROOM + 12 // above the circles and below their names: more air than in a row of cards
        const val GROW = 1.08f
        const val FACE = 0xFF2C211B.toInt()
        const val MOVE_MS = 200L
        const val REST_MS = 120L
        const val STRIP_END = SideMenu.EDGE - Screen.CARD_GAP // where the previous circle ends, as the previous title does
        const val GLOW_SATURATION = 0.7f // strong enough to know the app by, dark enough for a dark room
        const val GLOW_LIGHTNESS = 0.3f
    }
}
