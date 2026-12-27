package dev.alder

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The menu on the left of the main pages and Search: slim icons, whose names come out beside them while the remote is
 * on them, over a shade that lets them read on any page. Search and the pages are in the middle of the screen, and the
 * profile (Settings) is at the bottom. The clock is at the top right, in the same place as on the info page and in the player, and stays there when the menu opens.
 */
@SuppressLint("ViewConstructor")
internal class SideMenu(private val screen: Screen, letter: String, private val onSettings: () -> Unit) : FrameLayout(screen) {
    private val plain = screen.text("", Screen.BODY).typeface
    private val bold = screen.text("", Screen.BODY, bold = true).typeface
    private var open = false

    /** Closed, though the remote is still on a name: it waits there, unseen, for the first title of the page OK opened. */
    var shut = false
        private set

    fun shut() { shut = true; style() }
    fun reopen() { shut = false; style() }

    /** The open page's item: Left lands on it. */
    var here: View? = null
        set(value) { field = value; style() }

    private val shade = View(screen).apply {
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFF, 0xFC, 0xB0, 0x66, 0x50, 0x44, 0x40).map { (it shl 24) or (Screen.BASE and 0xFFFFFF) }.toIntArray())
        alpha = 0f
    }

    val updateDot = View(screen).apply { background = screen.rounded(Screen.TUNGSTEN, 4); visibility = View.GONE }

    private val profileName = screen.text(R.string.settings_title, Screen.BODY).apply { setSingleLine() }
    private val profile = LinearLayout(screen).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(screen.dp((ITEM_H - CIRCLE) / 2), 0, screen.dp(12), 0)
        addView(FrameLayout(screen).apply {
            addView(screen.text(letter, Screen.SMALL, bold = true, color = Screen.TUNGSTEN).apply {
                gravity = Gravity.CENTER
                background = screen.rounded(AVATAR, CIRCLE / 2)
            }, LayoutParams(-1, -1))
            addView(updateDot, LayoutParams(screen.dp(8), screen.dp(8), Gravity.TOP or Gravity.END))
        }, LinearLayout.LayoutParams(screen.dp(CIRCLE), screen.dp(CIRCLE)))
        addView(profileName, LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(11) })
        contentDescription = screen.getString(R.string.settings_title)
        isFocusable = true
        setOnFocusChangeListener { _, _ -> style() }
        setOnClickListener { onSettings() }
    }

    /** Search and the pages, in the order of Settings › Tabs. */
    val pages = LinearLayout(screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }

    val clock = SoftClock(screen)

    init {
        addView(shade, LayoutParams(-1, -1))
        // Many add-ons can bring more pages than fit: the list then scrolls with the remote.
        addView(ScrollView(screen).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(pages, LayoutParams(-1, -2))
        }, LayoutParams(screen.dp(WIDTH), -1).apply { leftMargin = screen.dp(X); topMargin = screen.dp(64); bottomMargin = screen.dp(64) })
        addView(profile, LayoutParams(screen.dp(WIDTH), screen.dp(ITEM_H), Gravity.BOTTOM).apply { leftMargin = screen.dp(X); bottomMargin = screen.dp(22) })
        addView(clock, clock.place())
        style()
    }

    /** An icon with its name beside it. The name is always there, unseen until the menu opens, so opening it moves nothing. */
    fun item(name: String, icon: Int) = screen.text(name, Screen.BODY).apply {
        id = View.generateViewId()
        isFocusable = true
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        val size = screen.dp(ICON)
        setPadding((screen.dp(ITEM_H) - size) / 2, 0, screen.dp(10), 0)
        compoundDrawablePadding = screen.dp(14)
        setCompoundDrawablesRelative(screen.getDrawable(icon)?.mutate()?.apply { setBounds(0, 0, size, size) }, null, null, null)
        setOnFocusChangeListener { _, _ -> style() }
    }

    fun add(item: View, at: Int = -1) = pages.addView(item, at,
        LinearLayout.LayoutParams(-1, screen.dp(ITEM_H)).apply { topMargin = screen.dp(3); bottomMargin = screen.dp(3) })

    private fun items() = (0 until pages.childCount).map { pages.getChildAt(it) as TextView }

    /** A light pill follows the remote; the open page has a tungsten icon and a small bar at its left. */
    fun style() {
        if (shut && !hasFocus() && screen.currentFocus != null) shut = false // the page has the remote now
        val nowOpen = hasFocus() && !shut
        if (nowOpen != open) {
            open = nowOpen
            shade.animate().alpha(if (open) 1f else 0f).setDuration(Screen.FOCUS_MS).start()
        }
        items().forEach { item ->
            val lit = open && item.isFocused
            val color = if (lit) Screen.BASE else if (item === here) Screen.TUNGSTEN else Screen.TEXT_2
            item.compoundDrawableTintList = ColorStateList.valueOf(color)
            item.setTextColor(if (open) color else Color.TRANSPARENT)
            item.typeface = if (item === here || lit) bold else plain
            item.background = if (lit) pill() else if (item === here) bar() else null
        }
        val onProfile = open && profile.isFocused
        profile.background = if (onProfile) pill() else null
        profileName.setTextColor(if (!open) Color.TRANSPARENT else if (onProfile) Screen.BASE else Screen.TEXT_2)
        profileName.typeface = if (onProfile) bold else plain
    }

    private fun pill() = screen.rounded(Screen.TEXT, ITEM_H / 2)

    private fun bar() = LayerDrawable(arrayOf(screen.rounded(Screen.TUNGSTEN, 2))).apply {
        setLayerSize(0, screen.dp(3), screen.dp(18))
        setLayerGravity(0, Gravity.START or Gravity.CENTER_VERTICAL)
    }

    // Only Left leads here: up or down a page, the icons beside its titles aren't in the way.
    override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
        val here = here
        if (hasFocus() || here == null) super.addFocusables(views, direction, focusableMode)
        else if (direction == View.FOCUS_LEFT || screen.currentFocus == null) views.add(here)
    }

    /**
     * The remote inside the menu: Up and Down go through it and stop at its ends, Right leaves it by [leave]. While it's
     * [shut], Left opens it again and the other directions go into the page.
     */
    fun onKey(event: KeyEvent, leave: () -> Unit): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || !hasFocus()) return false
        if (shut) when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> reopen()
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> leave()
            else -> return false
        } else when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                val stops = items().filter { it.visibility == View.VISIBLE } + profile
                val step = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1
                stops.getOrNull(stops.indexOfFirst { it.isFocused } + step)?.requestFocus()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> leave()
            KeyEvent.KEYCODE_DPAD_LEFT -> Unit
            else -> return false
        }
        return true
    }

    companion object {
        const val EDGE = 72 // dp: where the pages start, right of the icons
        /** dp: where rows are cut off on the left, as far from the profile's circle as that is from the screen's edge. */
        const val CUT = EDGE - Screen.CARD_GAP - Screen.PEEK
        private const val CIRCLE = 26
        private const val X = 7
        private const val WIDTH = 164
        private const val ITEM_H = 36
        private const val ICON = 19
        private const val AVATAR = 0xFF2C211B.toInt()

        /** The icon of a tab, by its id in [tabsFor]. */
        fun icon(tab: String) = when (tab) {
            "home" -> R.drawable.ic_home
            "discover" -> R.drawable.ic_discover
            "shows", "live" -> R.drawable.ic_tv
            "movies" -> R.drawable.ic_movie
            "library" -> R.drawable.ic_bookmark
            else -> R.drawable.ic_layers
        }
    }
}
