package io.github.ezn24.droidcar.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import io.github.ezn24.droidcar.R

/**
 * Phone UI styling helpers for the 2026-11-29 redesign (Morphe-like: connected card groups, a floating navigation pill
 * with a sliding indicator, press feedback). They restyle the existing views at runtime so every id and every piece of
 * state logic in `MainActivity` stays as it was.
 */
object MorphUi {
    const val GROUP_TAG = "group"

    /**
     * Turns each container tagged `group` into a stack of separate rounded segments: the old 1dp dividers become 3dp gaps,
     * the group's outer corners are large and the inner ones small. A leading header (section title / counter row) moves
     * out of the card. Segments hide when all their children are hidden (collapsible rows) and the corners follow the
     * visible ones.
     */
    fun groupCards(root: View) {
        val groups = ArrayList<LinearLayout>()
        collect(root, groups)
        groups.forEach { regroup(it) }
    }

    private fun collect(
        view: View,
        out: MutableList<LinearLayout>,
    ) {
        if (view is LinearLayout && view.tag == GROUP_TAG) out += view
        if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i), out)
    }

    private fun isDivider(view: View): Boolean =
        view.javaClass == View::class.java && (view.layoutParams?.height ?: 0) in 1..(3 * view.resources.displayMetrics.density).toInt()

    private fun isHeader(view: View): Boolean {
        if (view.isClickable) return false
        if (view is TextView) return true
        if (view !is LinearLayout || view.minimumHeight >= dp(view, 48)) return false
        for (i in 0 until view.childCount) if (view.getChildAt(i) !is TextView) return false
        return true
    }

    private fun regroup(container: LinearLayout) {
        val children = (0 until container.childCount).map { container.getChildAt(it) }
        if (children.isEmpty()) return
        val padStart = container.paddingStart
        val padEnd = container.paddingEnd
        container.removeAllViews()
        container.background = null
        container.setPadding(0, 0, 0, 0)

        var rest = children
        if (rest.size > 1 && isHeader(rest.first())) {
            val header = rest.first()
            header.setPadding(dp(container, 6), header.paddingTop, dp(container, 6), dp(container, 8))
            container.addView(header)
            rest = rest.drop(1)
        }
        val segments = ArrayList<LinearLayout>()
        var current: LinearLayout? = null
        for (child in rest) {
            if (isDivider(child)) {
                current = null
                continue
            }
            val seg =
                current ?: LinearLayout(container.context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(padStart, dp(container, 4), padEnd, dp(container, 4))
                    segments += this
                    container.addView(
                        this,
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                    )
                    current = this
                }
            seg.addView(child)
        }
        val gap = dp(container, 3)
        var signature = ""
        val restyle = {
            val visible = segments.filter { seg -> (0 until seg.childCount).any { seg.getChildAt(it).visibility != View.GONE } }
            val next = segments.joinToString("") { if (it in visible) "1" else "0" }
            if (next != signature) {
                signature = next
                segments.forEach { seg ->
                    val index = visible.indexOf(seg)
                    seg.visibility = if (index < 0) View.GONE else View.VISIBLE
                    if (index >= 0) {
                        seg.background = segmentBackground(seg, index == 0, index == visible.lastIndex)
                        (seg.layoutParams as LinearLayout.LayoutParams).topMargin = if (index == 0) 0 else gap
                    }
                }
                container.requestLayout()
            }
        }
        restyle()
        container.viewTreeObserver.addOnGlobalLayoutListener { restyle() }
    }

    private fun segmentBackground(
        view: View,
        first: Boolean,
        last: Boolean,
    ): Drawable {
        val big = dp(view, 22).toFloat()
        val small = dp(view, 8).toFloat()
        val top = if (first) big else small
        val bottom = if (last) big else small
        return GradientDrawable().apply {
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
            setColor(view.context.getColor(R.color.m3_surface_low))
            setStroke(dp(view, 1), view.context.getColor(R.color.m3_hairline))
        }
    }

    /**
     * Each child of [container] becomes one segment of a connected group (rows built in code, e.g. the car settings
     * menu): segment background by position, 3dp gaps, a bounded ripple on top, and the press scale.
     */
    fun segmentEach(container: LinearLayout) {
        val count = container.childCount
        for (i in 0 until count) {
            val row = container.getChildAt(i)
            row.background = segmentBackground(row, i == 0, i == count - 1)
            val ripple = android.util.TypedValue()
            row.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            row.foreground = row.context.getDrawable(ripple.resourceId)
            row.clipToOutline = true
            (row.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = if (i == 0) 0 else dp(row, 3)
            row.stateListAnimator = pressAnimator(row)
        }
        container.requestLayout()
    }

    /** Pressed views sink slightly (0.97) and spring back, on clickable rows, cards and buttons under [root]. */
    fun addPressFeedback(root: View) {
        if (root is android.widget.CompoundButton) return
        if (root.isClickable && (root is LinearLayout || root is android.widget.FrameLayout) && root.stateListAnimator == null) {
            root.stateListAnimator = pressAnimator(root)
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) addPressFeedback(root.getChildAt(i))
    }

    fun pressAnimator(view: View): StateListAnimator =
        StateListAnimator().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                ObjectAnimator
                    .ofPropertyValuesHolder(
                        view,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, 0.97f),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.97f),
                    ).setDuration(90),
            )
            addState(
                intArrayOf(),
                ObjectAnimator
                    .ofPropertyValuesHolder(
                        view,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f),
                    ).setDuration(160),
            )
        }

    /** Opens a collapsed section: its height grows from 0 to its content while it fades in. */
    fun expand(body: View) {
        val parentWidth = (body.parent as? View)?.width ?: 0
        body.measure(
            View.MeasureSpec.makeMeasureSpec(parentWidth - body.marginLeft() - body.marginRight(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val target = body.measuredHeight
        body.layoutParams.height = 0
        body.alpha = 0f
        body.visibility = View.VISIBLE
        ValueAnimator.ofInt(0, target).apply {
            duration = 280
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener {
                body.layoutParams.height = it.animatedValue as Int
                body.alpha = it.animatedFraction
                body.requestLayout()
            }
            addListener(
                object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        body.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        body.alpha = 1f
                        body.requestLayout()
                    }
                },
            )
            start()
        }
    }

    /** Closes a section: its height shrinks to 0 while it fades, then it is GONE. */
    fun collapse(body: View) {
        val start = body.height
        ValueAnimator.ofInt(start, 0).apply {
            duration = 220
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                body.layoutParams.height = it.animatedValue as Int
                body.alpha = 1f - it.animatedFraction
                body.requestLayout()
            }
            addListener(
                object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        body.visibility = View.GONE
                        body.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        body.alpha = 1f
                    }
                },
            )
            start()
        }
    }

    private fun View.marginLeft() = (layoutParams as? ViewGroup.MarginLayoutParams)?.leftMargin ?: 0

    private fun View.marginRight() = (layoutParams as? ViewGroup.MarginLayoutParams)?.rightMargin ?: 0

    /** A newly shown page rises and fades in. */
    fun revealPage(page: View) {
        page.alpha = 0f
        page.translationY = dp(page, 12).toFloat()
        page
            .animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220)
            .setInterpolator(DecelerateInterpolator(1.8f))
            .start()
    }

    fun dp(
        view: View,
        value: Int,
    ): Int = (value * view.resources.displayMetrics.density).toInt()
}

/**
 * Background of the floating navigation pill: the container plus one selection indicator that slides (and stretches)
 * from the old item to the new one instead of each item swapping its own highlight.
 */
class NavPillDrawable(
    private val host: View,
    containerColor: Int,
    strokeColor: Int,
    indicatorColor: Int,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = containerColor }
    private val stroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = host.resources.displayMetrics.density
        }
    private val indicator = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = indicatorColor }
    private val current = RectF()
    private val from = RectF()
    private val to = RectF()
    private var animator: ValueAnimator? = null
    private val shape = RectF()

    /** Moves the indicator onto [target] (a child of the host); jumps when [animate] is false or nothing was shown yet. */
    fun select(
        target: View,
        animate: Boolean,
    ) {
        to.set(target.left.toFloat(), target.top.toFloat(), target.right.toFloat(), target.bottom.toFloat())
        animator?.cancel()
        if (!animate || current.isEmpty) {
            current.set(to)
            invalidateSelf()
            return
        }
        from.set(current)
        animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320
                interpolator = DecelerateInterpolator(2f)
                addUpdateListener {
                    val t = it.animatedValue as Float
                    // The leading edge runs ahead and the trailing edge follows, so the pill stretches while it slides
                    val lead = minOf(1f, t * 1.35f)
                    val forwardX = to.centerX() >= from.centerX()
                    val forwardY = to.centerY() >= from.centerY()
                    current.left = lerp(from.left, to.left, if (forwardX) t else lead)
                    current.right = lerp(from.right, to.right, if (forwardX) lead else t)
                    current.top = lerp(from.top, to.top, if (forwardY) t else lead)
                    current.bottom = lerp(from.bottom, to.bottom, if (forwardY) lead else t)
                    invalidateSelf()
                }
                start()
            }
    }

    private fun lerp(
        a: Float,
        b: Float,
        t: Float,
    ) = a + (b - a) * t

    override fun draw(canvas: Canvas) {
        val b = bounds
        shape.set(b)
        val radius = minOf(b.width(), b.height()) / 2f
        canvas.drawRoundRect(shape, radius, radius, fill)
        val half = stroke.strokeWidth / 2
        shape.inset(half, half)
        canvas.drawRoundRect(shape, radius, radius, stroke)
        if (!current.isEmpty) {
            val r = minOf(current.width(), current.height()) / 2f
            canvas.drawRoundRect(current, r, r, indicator)
        }
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
