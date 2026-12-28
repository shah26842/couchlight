package dev.alder

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

internal fun pickCardImageUrl(
    live: Boolean,
    wide: Boolean,
    settled: Boolean,
    posterUrl: String?,
    artUrl: String?,
): String? = when {
    live -> posterUrl ?: artUrl
    wide -> artUrl ?: posterUrl?.takeIf { settled }
    else -> posterUrl ?: artUrl
}

internal fun needsCardMeta(
    live: Boolean,
    wide: Boolean,
    posterUrl: String?,
    artUrl: String?,
): Boolean = (posterUrl == null && artUrl == null) || (!live && wide && artUrl == null)

internal fun cardNeedsTitle(live: Boolean, wide: Boolean, loadedUrl: String?, posterUrl: String?): Boolean =
    loadedUrl == null || (!live && (wide || loadedUrl != posterUrl))

internal fun isLogoImage(
    hasAlpha: Boolean,
    bitmapWidth: Int,
    bitmapHeight: Int,
    cardWidthPx: Int,
    cardHeightPx: Int,
): Boolean {
    if (hasAlpha) return true
    if (bitmapHeight <= 0 || cardHeightPx <= 0) return false
    val shape = bitmapWidth / bitmapHeight.toFloat()
    val target = cardWidthPx / cardHeightPx.toFloat()
    return abs(shape - target) > 0.25f
}

internal fun railTargetScroll(index: Int, stepPx: Int, stripWidthPx: Int, scrollerWidthPx: Int): Int =
    minOf(index * stepPx, (stripWidthPx - scrollerWidthPx).coerceAtLeast(0))

/**
 * Where the remote goes when a row is drawn again: to the title it was on, wherever that is now. If that title is gone,
 * to the one that takes its place, or to the last one before it. -1 when nothing of the old row is left.
 */
internal fun placeInRedrawnRow(before: List<String>, at: Int, after: List<String>): Int {
    if (at < 0) return -1
    val place = after.withIndex().associate { (i, id) -> id to i }
    return (before.drop(at) + before.take(at).asReversed()).firstNotNullOfOrNull(place::get) ?: -1
}

internal fun isCardVisibleInRail(
    isFocused: Boolean,
    cardLeftPx: Int,
    cardRightPx: Int,
    scrollXPx: Int,
    scrollerWidthPx: Int,
    cullLeft: Boolean,
): Boolean = !cullLeft || isFocused || (cardRightPx > scrollXPx && cardLeftPx - scrollXPx < scrollerWidthPx)

internal fun cardBadgeLabel(newEpisodes: Int): String? = if (newEpisodes > 0) "+$newEpisodes" else null

/**
 * Shared media card across Home, Movies, Shows, My Lists, Discover, Details, Search, and Live TV.
 */
internal class MediaCardView(
    private val screen: Screen,
    val titleName: String,
    var posterUrl: String?,
    var artUrl: String? = null,
    val widthPx: Int = screen.dp(Screen.POSTER_W),
    val heightPx: Int = screen.dp(Screen.POSTER_H),
    val wide: Boolean = false,
    val grid: Boolean = false,
    val dimAlpha: Float = Screen.CARD_DIM,
    progress: Float = 0f,
    newEpisodes: Int = 0,
    val live: Boolean = false,
    var settled: Boolean = true,
    val fadeIn: Boolean = true,
    val retryOnFailure: Boolean = false,
    val liftShadow: Boolean = true,
    val note: String? = null, // a wide card says this instead of its name, once its picture is there
) : FrameLayout(screen) {

    var payload: Any? = null
    var spareArt: String? = null // for a wide card whose own picture is missing
    var onRequestMeta: (() -> Unit)? = null

    private val insetDp = if (wide) 14 else 12

    // Fading, a card that may overlap itself is drawn into a layer of its own first: an extra pass for every
    // card fading in or out. Fading each part on its own looks the same over 150 ms.
    override fun hasOverlappingRendering() = false

    private val image = ImageView(screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val face = object : FrameLayout(screen) { override fun hasOverlappingRendering() = false }.apply { alpha = 0f }
    // Darkens the cards beside the focused one. A shade, not transparency: a see-through card would let the
    // art behind it show through and look like it was floating on the poster.
    private val shade = View(screen).apply { setBackgroundColor(Color.BLACK); alpha = 0f }

    private val hasProgress = !grid && progress > 0f

    private val titleShadeMade = lazy {
        View(screen).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xE6000000.toInt(), 0x66000000, 0x00000000),
            )
        }.also { face.addView(it, 1, LayoutParams(-1, heightPx * 6 / 10, Gravity.BOTTOM)) }
    }
    private val titleShade by titleShadeMade

    // Keep the title on backdrop substitutes: cropped art may have no lettering.
    private val nameMade = lazy {
        screen.text(titleName, if (wide) Screen.BODY else Screen.SMALL, bold = true).apply {
            maxLines = if (wide) 1 else 2
            ellipsize = TextUtils.TruncateAt.END
            if (live) gravity = Gravity.CENTER
        }.also {
            face.addView(it, LayoutParams(
                if (live) -2 else -1,
                -2,
                if (live) Gravity.CENTER else Gravity.BOTTOM or Gravity.START,
            ).apply {
                if (live) setMargins(screen.dp(8), screen.dp(8), screen.dp(8), screen.dp(8))
                else setMargins(screen.dp(insetDp), 0, screen.dp(insetDp), screen.dp(if (hasProgress) 22 else 12))
            })
        }
    }
    private val nameView by nameMade

    private var shownUrl: String? = null
    private var wanted = false
    private var showing: Boolean? = null
    private var onFocusHandler: ((Boolean) -> Unit)? = null
    private var badgeView: TextView? = null
    private var shownNewEpisodes = newEpisodes
    private var mark: View? = null // watched
    private val share = progress

    init {
        setBackgroundColor(if (grid || !wide) Screen.CARD_PLACEHOLDER else Screen.BASE)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, screen.dp(Screen.CARD_RADIUS).toFloat())
        }
        clipToOutline = true

        face.addView(image, LayoutParams(-1, -1))
        if (wide && !live) titleShade.visibility = View.VISIBLE
        if (wide && !live) nameView.visibility = View.VISIBLE

        addView(face, LayoutParams(-1, -1))
        if (hasProgress) {
            addView(screen.progressBar(progress), LayoutParams(-1, screen.dp(3), Gravity.BOTTOM).apply {
                setMargins(screen.dp(insetDp), 0, screen.dp(insetDp), screen.dp(10))
            })
        }
        renderBadge()
        addView(shade, LayoutParams(-1, -1))

        isFocusable = true
        describe()
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        face.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setOnFocusChangeListener { _, has ->
            screen.run { lift(has, if (grid) Screen.GRID_GROW else Screen.CARD_GROW, shadow = liftShadow) }
            onFocusHandler?.invoke(has)
        }
    }

    fun setOnFocusChanged(handler: (Boolean) -> Unit) {
        onFocusHandler = handler
    }

    fun refresh(poster: String? = posterUrl, art: String? = artUrl, isSettled: Boolean = settled) {
        posterUrl = poster
        artUrl = art
        settled = isSettled
        if (wanted) load()
    }

    fun setNewEpisodes(count: Int) {
        if (shownNewEpisodes == count) return
        shownNewEpisodes = count
        renderBadge()
    }

    /** Follows whether the title was watched, for the mark in the corner. */
    fun follow(type: String, id: String) {
        if (!live) WatchedTitles.follow(this, type, id) { on ->
            mark?.let(::removeView)
            mark = if (on) View(screen).apply { background = WatchedMark(screen, screen.dp(24)) } else null
            mark?.let { addView(it, indexOfChild(shade), badgePlace(screen.dp(24))) }
            renderBadge()
            describe()
        }
    }

    private fun describe() {
        contentDescription = listOfNotNull(
            titleName,
            screen.getString(R.string.card_watched).takeIf { mark != null },
            screen.getString(R.string.card_progress, (share.coerceIn(0f, 1f) * 100).toInt()).takeIf { share > 0f && mark == null },
            screen.getString(R.string.player_live).takeIf { live },
            note?.takeIf { it.isNotEmpty() },
        ).joinToString(", ")
    }

    private fun badgePlace(width: Int) = LayoutParams(width, screen.dp(24), Gravity.TOP or Gravity.END).apply {
        setMargins(0, screen.dp(if (wide) 10 else 6), screen.dp(if (wide) 10 else 6), 0)
    }

    private fun renderBadge() {
        mark?.visibility = if (shownNewEpisodes > 0) View.GONE else View.VISIBLE // there's more to see
        val label = cardBadgeLabel(shownNewEpisodes)
        if (label == null) {
            badgeView?.let { removeView(it); badgeView = null }
            return
        }
        val view = badgeView ?: screen.text("", Screen.SMALL, bold = true, color = Screen.TUNGSTEN).apply {
            gravity = Gravity.CENTER
            background = screen.rounded(Screen.BASE, 12)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also {
            badgeView = it
            val shadeIndex = indexOfChild(shade).takeIf { i -> i >= 0 } ?: childCount
            addView(it, shadeIndex, badgePlace(-2))
        }
        view.text = label
        view.minWidth = screen.dp(24)
        view.setPadding(screen.dp(7), 0, screen.dp(7), 0)
    }

    /** In view or slid into a margin; the row's slide supplies the motion. */
    fun show(on: Boolean) {
        if (on == showing) return
        showing = on
        alpha = if (on) 1f else 0f
    }

    fun dim(on: Boolean, animate: Boolean = true) {
        if (dimAlpha == 0f) return
        val target = if (on) dimAlpha else 0f
        shade.animate().cancel()
        if (animate) shade.animate().alpha(target).setDuration(Screen.FOCUS_MS).start()
        else shade.alpha = target
    }

    /** On screen (or nearly): show the title until its picture is ready. */
    fun load() {
        wanted = true
        if (needsCardMeta(live, wide, posterUrl, artUrl)) {
            onRequestMeta?.invoke()
        }
        val url = pickCardImageUrl(live, wide, settled, posterUrl, artUrl) ?: run {
            if (live) face.background = screen.glass(Screen.CARD_RADIUS)
            nameView.visibility = View.VISIBLE
            face.alpha = 1f
            return
        }
        if (url == shownUrl) return
        shownUrl = url
        face.animate().cancel()
        face.alpha = 0f
        loadUrl(url, retry = retryOnFailure)
    }

    private fun loadUrl(url: String, retry: Boolean) {
        val imageWidth = (widthPx * Screen.CARD_GROW).toInt()
        image.animate().cancel()
        image.alpha = 1f
        if (!Images.cached(url, imageWidth) && Images.copy(url) == null && (grid || live)) {
            nameView.visibility = View.VISIBLE
            face.alpha = 1f
        }
        var now = true // from memory: no fade, it's simply there
        val fallbackArt = (if (wide) spareArt else artUrl)?.takeIf { it != url }
        Images.load(url, image, imageWidth, orElse = fallbackArt, failed = {
            if (retryOnFailure) {
                android.util.Log.w("Alder", "search poster failed: ${android.net.Uri.parse(url).host ?: "none"}" +
                    if (retry) ", trying again" else "")
            }
            if (retry) {
                postDelayed({ if (isAttachedToWindow && shownUrl == url) loadUrl(url, retry = false) }, 2_000L)
            } else {
                if (live) face.background = screen.glass(Screen.CARD_RADIUS)
                nameView.text = titleName
                nameView.visibility = View.VISIBLE
                face.alpha = 1f
            }
        }) {
            if (live) fitLogo()
            val showTitle = cardNeedsTitle(live, wide, image.tag as? String, posterUrl)
            if (showTitle) titleShade.visibility = View.VISIBLE
            else if (titleShadeMade.isInitialized()) titleShade.visibility = View.GONE
            if (note != null) nameView.text = note
            if (showTitle || nameMade.isInitialized()) nameView.visibility = if (showTitle) View.VISIBLE else View.INVISIBLE
            face.alpha = 1f
            if (!now && fadeIn) {
                image.alpha = 0f
                screen.run { image.enter(Screen.QUICK_MS) }.alpha(1f).start()
            }
            if (isFocused) screen.run { lift(true, if (grid) Screen.GRID_GROW else Screen.CARD_GROW, shadow = liftShadow) }
        }
        now = false
    }

    /** Far off screen: release decoded drawable. */
    fun unload() {
        if (!wanted && shownUrl == null && image.drawable == null) return
        wanted = false
        shownUrl = null
        face.animate().cancel()
        image.animate().cancel()
        image.tag = null
        image.setImageDrawable(null)
        image.setPadding(0, 0, 0, 0)
        face.background = null
        face.alpha = 0f
    }

    private fun fitLogo() {
        val bitmap = (image.drawable as? BitmapDrawable)?.bitmap ?: return
        val logo = isLogoImage(bitmap.hasAlpha(), bitmap.width, bitmap.height, widthPx, heightPx)
        image.scaleType = if (logo) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        val inset = if (logo) screen.dp(if (wide) 8 else 14) else 0
        image.setPadding(inset, inset, inset, inset)
        face.background = if (logo) screen.glass(Screen.CARD_RADIUS) else null
    }
}

/**
 * Shared horizontal card rail with D-pad left/right step navigation, focus memory,
 * smooth scrolling, and left-margin visibility culling so cards never clip as slivers.
 */
private const val GONE_MS = 180L // a removed card shrinks away
private const val GONE_SCALE = 0.8f
private const val CLOSE_MS = 320L // the cards after it slide over

internal class HorizontalCardRail(
    screen: Screen,
    private val cardGapPx: Int,
    private val paddingStartPx: Int,
    paddingTopPx: Int,
    paddingEndPx: Int = paddingStartPx,
    paddingBottomPx: Int = paddingTopPx,
    private val wideMotion: Boolean = false,
    private val stopAtStart: Boolean = true,
    private val cullLeft: Boolean = true,
) {
    val cards = mutableListOf<MediaCardView>()
    var selected = 0
        private set
    var held = false
        private set

    val stepPx: Int get() = (cards.firstOrNull()?.widthPx ?: 0) + cardGapPx

    var onScroll: (() -> Unit)? = null
    var onHoldEnd: ((selected: Int) -> Unit)? = null

    private var anim: ValueAnimator? = null
    private var landing = false // a card got the remote before the row had a size

    val strip = LinearLayout(screen).apply {
        setPadding(paddingStartPx, paddingTopPx, paddingEndPx, paddingBottomPx)
        clipToPadding = false
        clipChildren = false
    }

    val scroller: HorizontalScrollView = object : HorizontalScrollView(screen) {
        override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val left = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
            val right = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            if (closing && event.keyCode != KeyEvent.KEYCODE_BACK) return true
            if (!left && !right) return super.dispatchKeyEvent(event)
            if (event.action != KeyEvent.ACTION_DOWN) {
                val wasHeld = held
                held = false
                if (wasHeld) onHoldEnd?.invoke(selected)
                if (left && selected == 0 && !stopAtStart) return super.dispatchKeyEvent(event)
                return true
            }
            if (left && selected == 0 && !stopAtStart) return super.dispatchKeyEvent(event)
            held = event.repeatCount > 0
            if (shouldSkipRepeat(held, wideMotion, event.repeatCount)) return true
            cards.getOrNull(selected + if (left) -1 else 1)?.requestFocus()
            return true
        }

        // Coming in from above or below, the remote lands on the card this rail last had.
        override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
            if (!hasFocus() && (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN) && cards.isNotEmpty()) {
                views.add(cards[selected.coerceIn(cards.indices)])
            } else {
                super.addFocusables(views, direction, focusableMode)
            }
        }
    }.apply {
        isHorizontalScrollBarEnabled = false
        addView(strip)
        if (cullLeft) {
            strip.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> showVisibleCards() }
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> showVisibleCards() }
        }
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (landing && width > 0) {
                landing = false
                scrollTo(railTargetScroll(selected, stepPx, strip.width, width), 0)
            }
        }
        setOnScrollChangeListener { _, _, _, _, _ ->
            if (cullLeft) showVisibleCards()
            onScroll?.invoke()
        }
    }

    fun clearHeld() {
        held = false
    }

    fun appendCard(card: MediaCardView) {
        val index = cards.size
        cards += card
        strip.addView(card, LinearLayout.LayoutParams(card.widthPx, card.heightPx).apply {
            if (index > 0) marginStart = cardGapPx
        })
    }

    fun selectIndex(index: Int) {
        if (index in cards.indices) selected = index
    }

    fun focusSelected() = cards.getOrNull(selected)?.requestFocus() ?: false

    fun showVisibleCards() {
        if (!cullLeft) return
        val x = scroller.scrollX
        cards.forEach { card ->
            card.show(isCardVisibleInRail(card.isFocused, card.left, card.right, x, scroller.width, cullLeft))
        }
    }

    fun scrollToCard(index: Int): Int {
        selected = index
        anim?.cancel()
        // A new row opens at its card; it doesn't slide there from the start.
        if (!scroller.isLaidOut) {
            landing = true
            return index * stepPx
        }
        val startScroll = scroller.scrollX
        val targetScroll = railTargetScroll(index, stepPx, strip.width, scroller.width)
        if (cullLeft) showVisibleCards()
        val glideTime = rowGlideDuration(held, wideMotion, ViewConfiguration.getKeyRepeatDelay().toLong())
        anim = ValueAnimator.ofInt(startScroll, targetScroll).setDuration(glideTime).apply {
            interpolator = if (held) LinearInterpolator() else DecelerateInterpolator()
            addUpdateListener { scroller.scrollTo(it.animatedValue as Int, 0) }
            start()
        }
        return targetScroll
    }

    private var closing = false // a card is leaving: the remote waits for the others to settle

    /**
     * [card] shrinks away and the ones after it slide into its place, so the eye can follow what moved. [removed] runs once
     * it is off the list, with the card that belongs under the remote now.
     */
    fun remove(card: MediaCardView, removed: (next: MediaCardView) -> Unit) {
        val at = cards.indexOf(card)
        if (at < 0 || cards.size < 2 || closing) return
        closing = true
        anim?.cancel()
        val step = stepPx
        val from = scroller.scrollX
        val to = railTargetScroll(minOf(at, cards.size - 2), step, strip.width - step, scroller.width)
        val after = cards.drop(at + 1)
        after.filter { it.left - step - to < scroller.width }.forEach { it.show(true); it.load() }
        card.animate().alpha(0f).scaleX(GONE_SCALE).scaleY(GONE_SCALE).setDuration(GONE_MS).setInterpolator(Screen.EASE_IN).start()
        ValueAnimator.ofFloat(0f, 1f).setDuration(CLOSE_MS).apply {
            startDelay = GONE_MS * 2 / 3
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                val part = it.animatedValue as Float
                after.forEach { c -> c.translationX = -step * part }
                if (to != from) scroller.scrollTo(from + ((to - from) * part).toInt(), 0)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    closing = false
                    val place = cards.indexOf(card)
                    if (place < 0) return
                    cards.removeAt(place)
                    val next = cards[place.coerceAtMost(cards.lastIndex)]
                    selected = cards.indexOf(next)
                    removed(next) // it takes the remote before the old card goes, or Android would send it elsewhere
                    anim?.cancel()
                    strip.removeView(card)
                    after.forEach { it.translationX = 0f }
                    cards.firstOrNull()?.let { (it.layoutParams as LinearLayout.LayoutParams).marginStart = 0 }
                    scroller.scrollTo(to, 0)
                }
            })
            start()
        }
    }

    fun hasCardsBeyond(targetScroll: Int, rightMarginPx: Int): Boolean =
        cards.any { it.right - targetScroll > scroller.width - rightMarginPx }
}
