package ai.shiftlabs.shmex.overlay

import ai.shiftlabs.shmex.R
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The dictation bubble. A small circle while idle; it widens into a pill with a live
 * waveform while listening, shows a spinner while the words are being worked out, a tick
 * when they land, and a short sentence when something goes wrong.
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onStart()
        fun onFinish()
        fun onCancel()
        fun onMessageTapped()
        fun onDragged(dx: Float, dy: Float)
        fun onDragEnded()
    }

    sealed interface State {
        data object Idle : State
        data object Listening : State
        data object Working : State
        data object Done : State
        data class Message(val text: String, val isError: Boolean) : State
    }

    var state: State = State.Idle
        set(value) {
            if (field == value) return
            field = value
            onStateChanged()
        }

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val pad = dp(10f)            // room around the shape for its shadow
    private val bodyHeight = dp(48f)
    private val idleWidth = dp(48f)
    private val listeningWidth = dp(176f)
    private val maxMessageWidth = dp(280f)
    private var bodyWidth = idleWidth

    private val eggplant = ContextCompat.getColor(context, R.color.eggplant)
    private val rose = ContextCompat.getColor(context, R.color.rose)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = eggplant
        setShadowLayer(dp(6f), 0f, dp(2f), 0x55000000)
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = rose
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(3f)
        color = rose
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = dp(14f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val mic = ContextCompat.getDrawable(context, R.drawable.ic_mic)!!.mutate()
    private val body = RectF()
    private val arc = RectF()

    private val levels = FloatArray(BARS)
    private var shownLevels = FloatArray(BARS)
    private var spin = 0f
    private var widthAnimator: ValueAnimator? = null
    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            spin = it.animatedValue as Float
            for (i in 0 until BARS) shownLevels[i] += (levels[i] - shownLevels[i]) * 0.35f
            invalidate()
        }
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // shadow layers need it for shapes
        isHapticFeedbackEnabled = true
        contentDescription = context.getString(R.string.bubble_idle)
    }

    /** Feeds one loudness reading, 0 to 1; the bars scroll from right to left. */
    fun pushLevel(level: Float) {
        System.arraycopy(levels, 1, levels, 0, BARS - 1)
        levels[BARS - 1] = level
    }

    private fun onStateChanged() {
        val target = when (val s = state) {
            State.Listening -> listeningWidth
            is State.Message -> min(maxMessageWidth, textPaint.measureText(s.text) + dp(36f))
            else -> idleWidth
        }
        contentDescription = when (val s = state) {
            State.Idle -> context.getString(R.string.bubble_idle)
            State.Listening -> context.getString(R.string.bubble_listening)
            State.Working -> context.getString(R.string.bubble_working)
            State.Done -> ""
            is State.Message -> s.text
        }
        if (state == State.Listening) {
            levels.fill(0f)
            shownLevels.fill(0f)
        }
        if (state == State.Listening || state == State.Working) {
            if (!ticker.isStarted) ticker.start()
        } else {
            ticker.cancel()
        }
        fill.color = if ((state as? State.Message)?.isError == true) ERROR_FILL else eggplant
        animateWidth(target)
        invalidate()
    }

    private fun animateWidth(target: Float) {
        widthAnimator?.cancel()
        if (!isAttachedToWindow || abs(target - bodyWidth) < 1f) {
            bodyWidth = target
            requestLayout()
            return
        }
        widthAnimator = ValueAnimator.ofFloat(bodyWidth, target).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                bodyWidth = it.animatedValue as Float
                requestLayout()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        widthAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension((bodyWidth + pad * 2).roundToInt(), (bodyHeight + pad * 2).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        body.set(pad, pad, width - pad, height - pad)
        val radius = body.height() / 2
        canvas.drawRoundRect(body, radius, radius, fill)
        if (state !is State.Message) canvas.drawRoundRect(body, radius, radius, ring)
        val cy = body.centerY()

        when (val s = state) {
            State.Idle -> drawMic(canvas, body.centerX(), cy)
            State.Listening -> {
                // Cancel on the left, waveform in the middle, finish on the right.
                drawCross(canvas, body.left + radius, cy)
                drawBars(canvas, body.left + radius * 2, body.right - radius * 2, cy)
                drawTick(canvas, body.right - radius, cy)
            }
            State.Working -> {
                val r = dp(10f)
                arc.set(body.centerX() - r, cy - r, body.centerX() + r, cy + r)
                canvas.drawArc(arc, spin * 360f, 270f, false, stroke)
            }
            State.Done -> drawTick(canvas, body.centerX(), cy)
            is State.Message -> {
                val room = body.width() - dp(32f)
                val text = TextUtils.ellipsize(s.text, android.text.TextPaint(textPaint), room, TextUtils.TruncateAt.END)
                val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2
                canvas.drawText(text, 0, text.length, body.left + dp(16f), baseline, textPaint)
            }
        }
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float) {
        val half = dp(12f).roundToInt()
        mic.setBounds(cx.roundToInt() - half, cy.roundToInt() - half, cx.roundToInt() + half, cy.roundToInt() + half)
        mic.draw(canvas)
    }

    private fun drawBars(canvas: Canvas, left: Float, right: Float, cy: Float) {
        val step = (right - left) / (BARS - 1)
        val tallest = bodyHeight * 0.30f
        for (i in 0 until BARS) {
            val half = max(dp(1.5f), shownLevels[i] * tallest)
            val x = left + step * i
            canvas.drawLine(x, cy - half, x, cy + half, barPaint)
        }
    }

    private fun drawTick(canvas: Canvas, cx: Float, cy: Float) {
        val u = dp(5f)
        canvas.drawLine(cx - u * 1.2f, cy, cx - u * 0.3f, cy + u * 0.9f, stroke)
        canvas.drawLine(cx - u * 0.3f, cy + u * 0.9f, cx + u * 1.3f, cy - u * 0.9f, stroke)
    }

    private fun drawCross(canvas: Canvas, cx: Float, cy: Float) {
        val u = dp(4.5f)
        stroke.alpha = 170
        canvas.drawLine(cx - u, cy - u, cx + u, cy + u, stroke)
        canvas.drawLine(cx - u, cy + u, cx + u, cy - u, stroke)
        stroke.alpha = 255
    }

    // Touch: a tap acts on the current state; a drag (idle only) moves the bubble.
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX; downY = event.rawY
                lastX = downX; lastY = downY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && state == State.Idle &&
                    (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop)
                ) dragging = true
                if (dragging) {
                    listener.onDragged(event.rawX - lastX, event.rawY - lastY)
                    lastX = event.rawX; lastY = event.rawY
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) listener.onDragEnded() else onTap(event.x)
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) listener.onDragEnded()
                dragging = false
            }
        }
        return true
    }

    private fun onTap(x: Float) {
        when (state) {
            State.Idle -> {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                listener.onStart()
            }
            State.Listening -> {
                val onCancel = x < pad + bodyHeight
                performHapticFeedback(if (onCancel) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.CONFIRM)
                if (onCancel) listener.onCancel() else listener.onFinish()
            }
            is State.Message -> listener.onMessageTapped()
            State.Working, State.Done -> Unit
        }
    }

    companion object {
        private const val BARS = 13
        private const val ERROR_FILL = 0xFF8C2F39.toInt()
    }
}
