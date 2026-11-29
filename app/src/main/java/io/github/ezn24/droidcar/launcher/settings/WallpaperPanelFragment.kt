package io.github.ezn24.droidcar.launcher.settings

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.launcher.DockPrefs
import io.github.ezn24.droidcar.ui.WallpaperPresets
import io.github.ezn24.droidcar.ui.WallpaperStore
import io.github.ezn24.droidcar.util.Bg

/**
 * Car-side wallpaper picker: the dark and light slots (the car shows the one matching the phone's theme), built-in patterns,
 * the default and the user's own image when one was picked on the phone, plus the frosted-glass strength shared with the
 * dock, banners and music card ([DockPrefs.blur]). Picking a new photo stays on the phone: a gallery picker opened on the
 * car's display would be a phone-sized system dialog there. Changes reach the car within about a second
 * ([WallpaperStore.setSource] notifies the launcher).
 */
class WallpaperPanelFragment : SettingsPanelFragment() {
    private lateinit var grid: GridLayout
    private val slotTabs = HashMap<WallpaperStore.Slot, TextView>()
    private var slot = WallpaperStore.Slot.DARK

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = requireContext()
        slot = if (WallpaperStore.isNight(context)) WallpaperStore.Slot.DARK else WallpaperStore.Slot.LIGHT
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), dp(28))
            }
        Ios.largeTitle(column, SettingsMenus.titleOf(SettingsMenus.WALLPAPER))
        column.addView(segment(), LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(8) })
        column.addView(
            caption(getString(R.string.wp_car_follow_hint)),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )
        grid =
            GridLayout(context).apply {
                columnCount = COLUMNS
                clipChildren = false
            }
        column.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        column.addView(
            caption(getString(R.string.wp_car_photo_hint)),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) },
        )
        column.addView(glassRow(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        return ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(context.getColor(R.color.ios_bg_grouped))
            addView(column, FrameLayout.LayoutParams(-1, -2))
        }
    }

    override fun onViewCreated(view: View) {
        // Cell size follows the panel width, known only after layout
        grid.post { if (isAdded) fill(animate = true) }
    }

    /** Dark / light switch: a pill pair whose selected half slides its tint over. */
    private fun segment(): View {
        val context = requireContext()
        val bar =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                // iOS segmented control (car design): grey track, the chosen half raised
                setBackgroundResource(R.drawable.ios_segment)
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
        for ((tabSlot, label) in listOf(
            WallpaperStore.Slot.DARK to R.string.wp_dark_title,
            WallpaperStore.Slot.LIGHT to R.string.wp_light_title,
        )) {
            val tab =
                TextView(context).apply {
                    text = getString(label)
                    textSize = 14f
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (slot == tabSlot) return@setOnClickListener
                        slot = tabSlot
                        styleTabs()
                        fill(animate = true)
                    }
                }
            slotTabs[tabSlot] = tab
            bar.addView(tab, LinearLayout.LayoutParams(0, -1, 1f))
        }
        styleTabs()
        return bar
    }

    private fun styleTabs() {
        val context = requireContext()
        slotTabs.forEach { (tabSlot, tab) ->
            val on = tabSlot == slot
            tab.setTextColor(SettingsRows.color(context, R.attr.panelTextPrimary))
            tab.setTypeface(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
            tab.background = if (on) context.getDrawable(R.drawable.ios_segment_sel) else null
        }
    }

    /** Options for the current slot; thumbnails decode in the background and fade in. */
    private fun fill(animate: Boolean) {
        val context = requireContext()
        grid.removeAllViews()
        val current = WallpaperStore.source(context, slot)
        val options = mutableListOf<Pair<String, String>>()
        if (slot == WallpaperStore.Slot.LIGHT) options += WallpaperStore.SRC_SAME to getString(R.string.wp_same)
        options += WallpaperStore.SRC_DEFAULT to getString(R.string.wp_default)
        WallpaperPresets.ALL
            .sortedBy { it.light != (slot == WallpaperStore.Slot.LIGHT) }
            .forEach { options += (WallpaperStore.SRC_PRESET_PREFIX + it.id) to getString(it.nameRes) }
        if (WallpaperStore.hasUserImage(context, slot)) options += WallpaperStore.SRC_USER to getString(R.string.wp_custom)

        val gap = dp(10)
        val width = (grid.width.takeIf { it > 0 } ?: dp(480))
        val cellWidth = (width - gap * (COLUMNS - 1)) / COLUMNS
        val thumbHeight = cellWidth * 9 / 16
        options.forEachIndexed { index, (key, label) ->
            val cell = cell(key, label, key == current, cellWidth, thumbHeight)
            grid.addView(
                cell,
                GridLayout.LayoutParams().apply {
                    this.width = cellWidth
                    if (index % COLUMNS != COLUMNS - 1) rightMargin = gap
                    bottomMargin = gap
                },
            )
            if (animate) {
                cell.alpha = 0f
                cell.translationY = dp(8).toFloat()
                cell
                    .animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(index * STAGGER_MS)
                    .setDuration(FADE_MS)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                    .start()
            }
        }
    }

    private fun cell(
        key: String,
        label: String,
        selected: Boolean,
        cellWidth: Int,
        thumbHeight: Int,
    ): View {
        val context = requireContext()
        val accent = SettingsRows.color(context, R.attr.panelAccent)
        val item =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { choose(this, key) }
            }
        val frame =
            FrameLayout(context).apply {
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(SettingsRows.color(context, R.attr.panelRowBg))
                        if (selected) setStroke(dp(3), accent)
                    }
                val pad = if (selected) dp(4) else 0
                setPadding(pad, pad, pad, pad)
            }
        val image =
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(if (selected) 10 else 14).toFloat()
                        setColor(SettingsRows.color(context, R.attr.panelRowBg))
                    }
            }
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))
        if (key == WallpaperStore.SRC_SAME) {
            image.scaleType = ImageView.ScaleType.CENTER
            image.setImageResource(R.drawable.ic_moon)
            image.imageTintList =
                android.content.res.ColorStateList
                    .valueOf(accent)
        } else {
            val appContext = context.applicationContext
            val forSlot = slot
            Bg.run("wallpaper-thumb-car") {
                val thumb =
                    runCatching {
                        WallpaperStore
                            .decodeSource(appContext, forSlot, key, maxOf(cellWidth, thumbHeight) * 2)
                            ?.let { android.media.ThumbnailUtils.extractThumbnail(it, cellWidth, thumbHeight) }
                    }.getOrNull()
                image.post {
                    if (!isAdded || thumb == null) return@post
                    image.alpha = 0f
                    image.setImageBitmap(thumb)
                    image
                        .animate()
                        .alpha(1f)
                        .setDuration(FADE_MS)
                        .start()
                }
            }
        }
        item.addView(frame, LinearLayout.LayoutParams(cellWidth, thumbHeight))
        item.addView(
            TextView(context).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(SettingsRows.color(context, if (selected) R.attr.panelAccent else R.attr.panelTextSecondary))
                if (selected) setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, 0)
            },
        )
        return item
    }

    private fun choose(
        cell: View,
        key: String,
    ) {
        val context = requireContext()
        if (WallpaperStore.source(context, slot) == key) return
        WallpaperStore.setSource(context, slot, key)
        // A short press-in on the picked cell, then the grid redraws its selection ring
        cell
            .animate()
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(PRESS_MS)
            .withEndAction {
                if (!isAdded) return@withEndAction
                fill(animate = false)
            }.start()
    }

    /** Frosted-glass strength (the dock, notification banners and music card share it). */
    private fun glassRow(): View {
        val context = requireContext()
        val box =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(SettingsRows.color(context, R.attr.panelRowBg))
                    }
                setPadding(dp(16), dp(14), dp(16), dp(10))
            }
        val head = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(
            TextView(context).apply {
                text = getString(R.string.wp_glass_title)
                textSize = 16f
                setTextColor(SettingsRows.color(context, R.attr.panelTextPrimary))
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        val value =
            TextView(context).apply {
                textSize = 15f
                setTextColor(SettingsRows.color(context, R.attr.panelAccent))
            }
        head.addView(value)
        box.addView(head)
        box.addView(
            TextView(context).apply {
                text = getString(R.string.wp_glass_desc)
                textSize = 13f
                setTextColor(SettingsRows.color(context, R.attr.panelTextSecondary))
                setPadding(0, dp(2), 0, dp(4))
            },
        )
        val seek =
            SeekBar(context).apply {
                max = 100
                progress = DockPrefs.blur(context)
            }
        value.text = "${seek.progress}%"
        seek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean,
                ) {
                    if (!fromUser) return
                    value.text = "$progress%"
                    DockPrefs.setBlur(context, progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            },
        )
        box.addView(seek, LinearLayout.LayoutParams(-1, dp(40)))
        return box
    }

    private fun caption(text: String): TextView =
        TextView(requireContext()).apply {
            this.text = text
            textSize = 13f
            setTextColor(SettingsRows.color(requireContext(), R.attr.panelTextSecondary))
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val COLUMNS = 4
        const val FADE_MS = 220L
        const val STAGGER_MS = 25L
        const val PRESS_MS = 90L
    }
}
