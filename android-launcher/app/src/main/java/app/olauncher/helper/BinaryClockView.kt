package app.olauncher.helper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.View
import java.util.Calendar

/**
 * Time as lit dots, one column per digit in binary coded decimal: hours | minutes.
 * Rows from top to bottom are 8, 4, 2 and 1; the tens columns only need 2 (hours) and 3 (minutes) rows.
 */
class BinaryClockView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val dot = 26 * density
    private val gap = 11 * density
    private val groupGap = 26 * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // dim dots stay visible on black; lit dots fade from a light to a stronger blue, top row to bottom row
    private val off = 0xFF1E252C.toInt()
    private val litTop = 0xFFD6E3FF.toInt()
    private val litBottom = 0xFF7FB5FF.toInt()

    private val tick = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.registerReceiver(tick, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        invalidate()
    }

    override fun onDetachedFromWindow() {
        try {
            context.unregisterReceiver(tick)
        } catch (_: Exception) {
        }
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = 4 * dot + 2 * gap + groupGap
        val h = 4 * dot + 3 * gap
        setMeasuredDimension(w.toInt() + 2, h.toInt() + 2)
    }

    private fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )

    override fun onDraw(canvas: Canvas) {
        val now = Calendar.getInstance()
        var hour = now.get(Calendar.HOUR_OF_DAY)
        if (!DateFormat.is24HourFormat(context)) hour = if (hour % 12 == 0) 12 else hour % 12
        val minute = now.get(Calendar.MINUTE)
        val digits = intArrayOf(hour / 10, hour % 10, minute / 10, minute % 10)
        val rowsInColumn = intArrayOf(2, 4, 3, 4)

        var x = 1f
        for (c in 0..3) {
            if (c == 2) x += groupGap - gap // wider space between hours and minutes
            val rows = rowsInColumn[c]
            for (r in 0 until 4) {
                val bit = 3 - r // top row is 8, bottom row is 1
                if (r < 4 - rows) continue // tens columns are shorter and aligned to the bottom
                val lit = digits[c] shr bit and 1 == 1
                paint.color = if (lit) mix(litTop, litBottom, r / 3f) else off
                canvas.drawCircle(x + dot / 2, 1f + r * (dot + gap) + dot / 2, dot / 2, paint)
            }
            x += dot + gap
        }
    }
}
