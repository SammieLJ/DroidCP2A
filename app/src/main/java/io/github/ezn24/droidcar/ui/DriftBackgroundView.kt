package io.github.ezn24.droidcar.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import io.github.ezn24.droidcar.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * Phone page background: three large translucent circles drifting slowly (one lap takes about a minute). Redraws at
 * ~20 fps only while [paused] is false; MainActivity pauses it while the page is covered by the dim overlay or in the
 * background (the home page stays the foreground Activity during a session, AGENTS.md section 16).
 */
class DriftBackgroundView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : View(context, attrs) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val startedAt = SystemClock.uptimeMillis()
        private val tick = Runnable { invalidate() }

        var paused = true
            set(value) {
                if (field == value) return
                field = value
                removeCallbacks(tick)
                if (!value) invalidate()
            }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val base = context.getColor(R.color.m3_on_surface)
            val t = (SystemClock.uptimeMillis() - startedAt) / 1000.0
            // (center x, center y as fractions, radius as a fraction of the width, speed, phase, alpha)
            for ((cx, cy, r, speed, phase, alpha) in CIRCLES) {
                val x = w * cx + w * 0.06f * cos(t * speed + phase).toFloat()
                val y = h * cy + w * 0.08f * sin(t * speed * 0.8 + phase).toFloat()
                paint.color = (base and 0x00FFFFFF) or (alpha shl 24)
                canvas.drawCircle(x, y, w * r, paint)
            }
            if (!paused) postDelayed(tick, FRAME_MS)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(tick)
            super.onDetachedFromWindow()
        }

        private data class Circle(
            val cx: Float,
            val cy: Float,
            val r: Float,
            val speed: Double,
            val phase: Double,
            val alpha: Int,
        )

        private companion object {
            const val FRAME_MS = 50L
            val CIRCLES =
                listOf(
                    Circle(1.05f, 0.04f, 0.42f, 0.10, 0.0, 9),
                    Circle(-0.12f, 0.46f, 0.50f, 0.08, 2.1, 8),
                    Circle(0.98f, 0.84f, 0.34f, 0.12, 4.2, 7),
                )
        }
    }
