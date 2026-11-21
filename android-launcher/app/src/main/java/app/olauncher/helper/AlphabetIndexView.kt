package app.olauncher.helper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/** Thin A-Z strip on the right edge of the app grid, like the one in the One UI app drawer. */
class AlphabetIndexView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var letters: List<Char> = emptyList()
        set(value) {
            field = value
            invalidate()
        }
    var onLetter: ((Char) -> Unit)? = null
    var onRelease: (() -> Unit)? = null

    private var active = -1
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFC4C6D0.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 11 * resources.displayMetrics.scaledDensity
    }

    override fun onDraw(canvas: Canvas) {
        if (letters.isEmpty()) return
        val step = height.toFloat() / letters.size
        val offset = (paint.descent() + paint.ascent()) / 2
        letters.forEachIndexed { i, c ->
            paint.color = if (i == active) 0xFFAAC7FF.toInt() else 0xFFC4C6D0.toInt()
            canvas.drawText(c.toString(), width / 2f, step * (i + 0.5f) - offset, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val i = (event.y / height * letters.size).toInt().coerceIn(0, letters.size - 1)
                if (i != active) {
                    active = i
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onLetter?.invoke(letters[i])
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active = -1
                invalidate()
                onRelease?.invoke()
            }
        }
        return true
    }
}
