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
import android.widget.TextClock
import android.widget.TextView

/**
 * The menu on the left of the main pages and Search: slim icons, whose names come out beside them while the remote is
 * on them, over a shade that lets them read on any page. The profile (Settings) is at the top, Search and the pages are
 * in the middle, and the TV's other apps at the bottom. The clock is under the profile, where a
 * page's picture has always faded to dark.
 */
@SuppressLint("ViewConstructor")
internal class SideMenu(private val screen: Screen, letter: String, private val onSettings: () -> Unit, private val onApps: () -> Unit) : FrameLayout(screen) {
    private val plain = screen.text("", Screen.BODY).typeface
    private val bold = screen.text("", Screen.BODY, bold = true).typeface
    private var open = false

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
        setPadding(screen.dp(3), 0, screen.dp(12), 0)
        addView(FrameLayout(screen).apply {
            addView(screen.text(letter, Screen.SMALL, bold = true, color = Screen.TUNGSTEN).apply {
                gravity = Gravity.CENTER
                background = screen.rounded(AVATAR, 15)
            }, LayoutParams(-1, -1))
            addView(updateDot, LayoutParams(screen.dp(8), screen.dp(8), Gravity.TOP or Gravity.END))
        }, LinearLayout.LayoutParams(screen.dp(30), screen.dp(30)))
        addView(profileName, LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(9) })
        contentDescription = screen.getString(R.string.settings_title)
        isFocusable = true
        setOnFocusChangeListener { _, _ -> style() }
        setOnClickListener { onSettings() }
    }

    /** Search and the pages. */
    val pages = LinearLayout(screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }

    private val apps = item(screen.getString(R.string.apps), R.drawable.ic_apps).apply { setOnClickListener { onApps() } }

    private val clock = TextClock(screen).apply {
        format12Hour = "h:mm" // no room for AM or PM
        format24Hour = "HH:mm"
        typeface = plain
        textSize = CLOCK
        gravity = Gravity.CENTER
        setTextColor(Screen.TEXT)
    }

    init {
        addView(shade, LayoutParams(-1, -1))
        addView(profile, LayoutParams(screen.dp(WIDTH), screen.dp(ITEM_H)).apply { leftMargin = screen.dp(X); topMargin = screen.dp(19) })
        // Many add-ons can bring more pages than fit: the list then scrolls with the remote.
        addView(ScrollView(screen).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(pages, LayoutParams(-1, -2))
        }, LayoutParams(screen.dp(WIDTH), -1).apply { leftMargin = screen.dp(X); topMargin = screen.dp(80); bottomMargin = screen.dp(80) })
        addView(apps, LayoutParams(screen.dp(WIDTH), screen.dp(ITEM_H), Gravity.BOTTOM).apply { leftMargin = screen.dp(X); bottomMargin = screen.dp(22) })
        addView(clock, LayoutParams(screen.dp(2 * (X + 18)), -2).apply { topMargin = screen.dp(57) }) // centred under the icon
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
        val nowOpen = hasFocus()
        if (nowOpen != open) {
            open = nowOpen
            shade.animate().alpha(if (open) 1f else 0f).setDuration(Screen.FOCUS_MS).start()
            // Open, the clock joins the names: in line with them, and as large.
            val width = clock.paint.measureText(clock.text.toString())
            val left = (clock.width - width) / 2
            clock.pivotX = left
            clock.pivotY = clock.height / 2f
            val size = if (open) Screen.BODY / CLOCK else 1f
            clock.setTextColor(if (open) Screen.TEXT_2 else Screen.TEXT)
            clock.animate().translationX(if (open) screen.dp(NAMES_X) - left else 0f).scaleX(size).scaleY(size).setDuration(Screen.FOCUS_MS).start()
        }
        (items() + apps).forEach { item ->
            val color = if (item.isFocused) Screen.BASE else if (item === here) Screen.TUNGSTEN else Screen.TEXT_2
            item.compoundDrawableTintList = ColorStateList.valueOf(color)
            item.setTextColor(if (open) color else Color.TRANSPARENT)
            item.typeface = if (item === here || item.isFocused) bold else plain
            item.background = if (item.isFocused) pill() else if (item === here) bar() else null
        }
        profile.background = if (profile.isFocused) pill() else null
        profileName.setTextColor(if (!open) Color.TRANSPARENT else if (profile.isFocused) Screen.BASE else Screen.TEXT_2)
        profileName.typeface = if (profile.isFocused) bold else plain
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

    /** The remote inside the menu: Up and Down go through it and stop at its ends, Right leaves it by [leave]. */
    fun onKey(event: KeyEvent, leave: () -> Unit): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || !hasFocus()) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                val stops = listOf(profile) + items().filter { it.visibility == View.VISIBLE } + apps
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
        private const val X = 10 // dp
        private const val WIDTH = 164
        private const val ITEM_H = 36
        private const val ICON = 19
        private const val NAMES_X = X + 3 + 30 + 9 // after the profile icon and its margins, as the other names
        private const val CLOCK = 11.5f // sp: as wide as the profile icon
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
