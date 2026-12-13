package tv.nasarcade

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/** Low-contrast pixel ships crossing the launcher backdrop and firing short laser bursts. */
class RetroParticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private data class Ship(val lane: Float, val speed: Float, val offset: Float, val color: Int, val scale: Float)
    private val start = SystemClock.uptimeMillis()
    private val paint = Paint().apply { isAntiAlias = false }
    private val ships = listOf(
        Ship(0.16f, 72f, 0f, 0xff35d0d2.toInt(), 1.35f),
        Ship(0.34f, 54f, 150f, 0xff8d82ff.toInt(), 1.12f),
        Ship(0.52f, 88f, 310f, 0xffffa45b.toInt(), 1.25f),
        Ship(0.70f, 61f, 470f, 0xff5ee0a0.toInt(), 1.08f),
        Ship(0.86f, 78f, 620f, 0xff35d0d2.toInt(), 0.96f)
    )

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat()
        val height = height.toFloat()
        if (width <= 0f || height <= 0f) return
        val seconds = (SystemClock.uptimeMillis() - start) / 1000f
        ships.forEachIndexed { index, ship ->
            val scale = ship.scale * resources.displayMetrics.density
            val cycle = seconds * ship.speed + ship.offset
            val x = (cycle % (width + 110f * scale)) - 70f * scale
            val y = height * ship.lane + sin(seconds * 1.25f + index) * 9f * scale
            val pulse = (0.32f + 0.68f * ((sin(seconds * 2.1f + index * 1.7f) + 1f) / 2f))
            val alpha = (150f * pulse).toInt().coerceIn(72, 190)
            drawShip(canvas, x, y, scale, ship.color, alpha)
            val shotPhase = (seconds * (1.1f + index * 0.13f) + index * 0.7f) % 2.6f
            if (shotPhase < 0.38f) {
                val shotAlpha = (alpha * (1f - shotPhase / 0.38f)).toInt().coerceAtLeast(0)
                paint.color = (shotAlpha shl 24) or 0x00b9faff
                canvas.drawRect(x + 22f * scale, y + 4f * scale, x + (42f + 34f * (1f - shotPhase / 0.38f)) * scale, y + 8f * scale, paint)
            }
        }
        postInvalidateDelayed(32L)
    }

    private fun drawShip(canvas: Canvas, x: Float, y: Float, scale: Float, color: Int, alpha: Int) {
        fun pixel(left: Float, top: Float, right: Float, bottom: Float, tint: Int = color) {
            paint.color = (alpha shl 24) or (tint and 0x00ffffff)
            canvas.drawRect(
                RectF(x + left * scale, y + top * scale, x + right * scale, y + bottom * scale),
                paint
            )
        }
        // Tiny 8-bit fighter silhouette, moving horizontally across the backdrop.
        pixel(0f, 5f, 8f, 9f)
        pixel(6f, 2f, 18f, 12f)
        pixel(16f, 4f, 24f, 10f)
        pixel(20f, 6f, 28f, 8f, 0xffdffcff.toInt())
        pixel(4f, 1f, 10f, 4f)
        pixel(4f, 10f, 10f, 13f)
        pixel(10f, 0f, 14f, 3f, 0xfff4fbff.toInt())
        pixel(10f, 11f, 14f, 14f, 0xfff4fbff.toInt())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        invalidate()
    }
}
