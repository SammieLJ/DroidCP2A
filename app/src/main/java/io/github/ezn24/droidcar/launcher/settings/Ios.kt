package io.github.ezn24.droidcar.launcher.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import io.github.ezn24.droidcar.R

/**
 * iOS-like building blocks for the car settings (user decision 2026-11-29: the car has its own design, unlike the
 * phone's Material / Morphe one). Inset grouped tables after UITableView: grey grouped background, white / dark
 * cell groups with 10dp corners, hairline separators inset to the text, section headers and footers in the
 * secondary label colour, green switches, the segmented control, the slider. All in Views (the car side stays on
 * Views), coloured by the ios_* resources so light / dark follows the phone.
 */
object Ios {
    fun dp(
        context: Context,
        value: Float,
    ): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    /** Scrolling page on the grouped background; returns the scroll view and its column. */
    fun page(context: Context): Pair<ScrollView, LinearLayout> {
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 20f), dp(context, 8f), dp(context, 20f), dp(context, 28f))
            }
        val scroll =
            ScrollView(context).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
                setBackgroundColor(context.getColor(R.color.ios_bg_grouped))
                addView(column)
            }
        return scroll to column
    }

    /** The page's large title (iOS navigation large title). */
    fun largeTitle(
        parent: LinearLayout,
        text: String,
    ): TextView =
        TextView(parent.context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(context.getColor(R.color.ios_label))
            setPadding(dp(context, 4f), dp(context, 10f), 0, dp(context, 6f))
            parent.addView(this)
        }

    /** Grey uppercase-style header over a group. */
    fun header(
        parent: LinearLayout,
        text: String,
    ): TextView =
        TextView(parent.context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(context.getColor(R.color.ios_label_secondary))
            setPadding(dp(context, 16f), dp(context, 22f), dp(context, 16f), dp(context, 7f))
            tag = HEADER_TAG
            parent.addView(this)
        }

    /** Explanation under a group. */
    fun footer(
        parent: LinearLayout,
        text: String,
    ): TextView =
        TextView(parent.context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(0f, 1.15f)
            setTextColor(context.getColor(R.color.ios_label_secondary))
            setPadding(dp(context, 16f), dp(context, 7f), dp(context, 16f), 0)
            parent.addView(this)
        }

    /** A rounded cell group; rows added with [row] get separators between them. */
    fun group(parent: LinearLayout): LinearLayout =
        LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.ios_cell)
            clipToOutline = true
            // Space above a group unless a header sits right over it (headers carry their own spacing)
            val last = if (parent.childCount > 0) parent.getChildAt(parent.childCount - 1) else null
            parent.addView(
                this,
                LinearLayout.LayoutParams(-1, -2).apply {
                    if (last != null && last.tag != HEADER_TAG) topMargin = dp(context, if (last is TextView) 18f else 20f)
                },
            )
        }

    private const val HEADER_TAG = "ios_header"

    /**
     * A table row: optional icon tile, title over an optional subtitle, and an accessory on the right. Tappable rows
     * grey while pressed. Returns the row.
     */
    fun row(
        group: LinearLayout,
        title: String,
        subtitle: String? = null,
        icon: Int? = null,
        tile: Int = R.color.ios_blue,
        accessory: View? = null,
        titleColor: Int = R.color.ios_label,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val context = group.context
        separatorIfNeeded(group, if (icon != null) 60f else 16f)
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(context, 48f)
                setPadding(dp(context, 16f), dp(context, 8f), dp(context, 14f), dp(context, 8f))
                if (onClick != null) {
                    setBackgroundResource(R.drawable.ios_row)
                    isFocusable = true
                    isClickable = true
                    setOnClickListener { onClick() }
                }
            }
        if (icon != null) {
            row.addView(
                tileIcon(context, icon, tile),
                LinearLayout.LayoutParams(dp(context, 29f), dp(context, 29f)).apply {
                    rightMargin =
                        dp(context, 15f)
                },
            )
        }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(context.getColor(titleColor))
            },
        )
        if (!subtitle.isNullOrEmpty()) {
            texts.addView(
                TextView(context).apply {
                    text = subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(context.getColor(R.color.ios_label_secondary))
                    setPadding(0, dp(context, 2f), 0, 0)
                },
            )
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (accessory != null) {
            row.addView(accessory, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(context, 10f) })
        }
        group.addView(row, LinearLayout.LayoutParams(-1, -2))
        return row
    }

    /** Hairline between rows, inset to where the text starts (iOS). */
    fun separatorIfNeeded(
        group: LinearLayout,
        insetDp: Float,
    ) {
        if (group.childCount == 0) return
        val context = group.context
        group.addView(
            View(context).apply { setBackgroundColor(context.getColor(R.color.ios_separator)) },
            LinearLayout.LayoutParams(-1, maxOf(1, dp(context, 0.5f))).apply { leftMargin = dp(context, insetDp) },
        )
    }

    /** Settings icon tile: white glyph on a rounded square of [tile] colour. */
    fun tileIcon(
        context: Context,
        icon: Int,
        tile: Int,
    ): View =
        FrameLayout(context).apply {
            setBackgroundResource(R.drawable.ios_tile)
            backgroundTintList = ColorStateList.valueOf(context.getColor(tile))
            addView(
                ImageView(context).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(android.graphics.Color.WHITE)
                },
                FrameLayout.LayoutParams(dp(context, 19f), dp(context, 19f), Gravity.CENTER),
            )
        }

    /** The green iOS switch. */
    fun switch(
        context: Context,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): SwitchCompat =
        SwitchCompat(context).apply {
            isChecked = checked
            showText = false
            thumbDrawable = context.getDrawable(R.drawable.ios_switch_thumb)
            trackDrawable = context.getDrawable(R.drawable.ios_switch_track)
            thumbTintList = null
            trackTintList = null
            background = null
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    /** A switch row; tapping anywhere on the row toggles it. */
    fun switchRow(
        group: LinearLayout,
        title: String,
        checked: Boolean,
        subtitle: String? = null,
        icon: Int? = null,
        tile: Int = R.color.ios_blue,
        onChange: (Boolean) -> Unit,
    ): SwitchCompat {
        val switch = switch(group.context, checked, onChange)
        row(group, title, subtitle, icon, tile, switch) { switch.toggle() }
        return switch
    }

    /** Value in the secondary colour and a grey chevron (a row that opens a choice). */
    fun valueAccessory(
        context: Context,
        value: String,
    ): TextView =
        TextView(context).apply {
            text = value
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(context.getColor(R.color.ios_label_secondary))
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron_right, 0)
            compoundDrawablePadding = dp(context, 6f)
            compoundDrawableTintList = ColorStateList.valueOf(context.getColor(R.color.ios_label_tertiary))
        }

    /** Grey chevron alone. */
    fun chevron(context: Context): ImageView =
        ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_right)
            imageTintList = ColorStateList.valueOf(context.getColor(R.color.ios_label_tertiary))
        }

    /**
     * The segmented control: a grey track with the selected segment raised. [onSelect] is called with the new index;
     * returns the control and a function that moves the selection.
     */
    fun segmented(
        context: Context,
        options: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit,
    ): Pair<LinearLayout, (Int) -> Unit> {
        val track =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundResource(R.drawable.ios_segment)
                val p = dp(context, 2f)
                setPadding(p, p, p, p)
            }
        val cells =
            options.map { label ->
                TextView(context).apply {
                    text = label
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(context.getColor(R.color.ios_label))
                    setPadding(dp(context, 14f), dp(context, 6f), dp(context, 14f), dp(context, 6f))
                    isFocusable = true
                }
            }
        val select: (Int) -> Unit = { index ->
            cells.forEachIndexed { i, cell ->
                val on = i == index
                cell.background = if (on) context.getDrawable(R.drawable.ios_segment_sel) else null
                cell.typeface = Typeface.create(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        cells.forEachIndexed { i, cell ->
            track.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            cell.setOnClickListener {
                select(i)
                onSelect(i)
            }
        }
        select(selected)
        return track to select
    }

    /** A row holding a full-width segmented control under its title. */
    fun segmentedRow(
        group: LinearLayout,
        title: String,
        options: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit,
    ) {
        val context = group.context
        separatorIfNeeded(group, 16f)
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 16f), dp(context, 12f), dp(context, 16f), dp(context, 12f))
            }
        column.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(context.getColor(R.color.ios_label))
            },
        )
        val (control, _) = segmented(context, options, selected, onSelect)
        column.addView(control, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(context, 10f) })
        group.addView(column, LinearLayout.LayoutParams(-1, -2))
    }

    /**
     * Slider row: title with the live value on the right, the iOS slider under it. Progress runs 0..[steps];
     * [format] turns a step into the shown value; [onChange] fires while dragging (fromUser), [onStop] on release.
     */
    fun sliderRow(
        group: LinearLayout,
        title: String,
        steps: Int,
        progress: Int,
        format: (Int) -> String,
        onChange: (Int) -> Unit = {},
        onStop: (Int) -> Unit = {},
    ): SeekBar {
        val context = group.context
        val value =
            TextView(context).apply {
                text = format(progress)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(context.getColor(R.color.ios_label_secondary))
            }
        val row = row(group, title, accessory = value)
        val wrapper =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
        val index = group.indexOfChild(row)
        group.removeView(row)
        wrapper.addView(row)
        val seek =
            SeekBar(context).apply {
                max = steps
                this.progress = progress
                progressDrawable = context.getDrawable(R.drawable.ios_slider_track)
                thumb = context.getDrawable(R.drawable.ios_slider_thumb)
                splitTrack = false
                background = null
                minHeight = dp(context, 4f)
                maxHeight = dp(context, 4f)
                setPadding(dp(context, 30f), dp(context, 6f), dp(context, 30f), dp(context, 14f))
                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(
                            bar: SeekBar,
                            p: Int,
                            fromUser: Boolean,
                        ) {
                            value.text = format(p)
                            if (fromUser) onChange(p)
                        }

                        override fun onStartTrackingTouch(bar: SeekBar) = Unit

                        override fun onStopTrackingTouch(bar: SeekBar) = onStop(bar.progress)
                    },
                )
            }
        wrapper.addView(seek, LinearLayout.LayoutParams(-1, dp(context, 44f)))
        group.addView(wrapper, index, ViewGroup.LayoutParams(-1, -2))
        return seek
    }
}
