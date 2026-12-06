package com.voiceflow.spike

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * Indicador minimalista tipo Windows, anclado a un borde.
 *
 * - Colapsado: una linea vertical fina en el borde, 50% transparente.
 * - Expandido: una pastilla/rectangulo pequeno con micro, onda o estado.
 * - No hay iconos de recursos: todo se dibuja a mano.
 */
class BubbleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class State { COLLAPSED, IDLE, RECORDING, TRANSCRIBING, AI, OK, ERROR }
    enum class Edge { LEFT, RIGHT }

    private var state = State.COLLAPSED
    private var edge = Edge.RIGHT
    private var selectionReady = false
    private var amplitude = 0f
    private val history = FloatArray(BAR_COUNT)

    private val density = resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val rect = RectF()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    fun setEdge(value: Edge) {
        if (edge == value) return
        edge = value
        invalidate()
    }

    /**
     * Hay una seleccion de texto en el campo enfocado: el proximo dictado sera una instruccion
     * de edicion. Se indica solo con el color del micro/linea; no se anade ningun icono.
     */
    fun setSelectionReady(value: Boolean) {
        if (selectionReady == value) return
        selectionReady = value
        invalidate()
    }

    fun isSelectionReady(): Boolean = selectionReady

    fun setState(newState: State) {
        state = newState
        if (newState != State.RECORDING) amplitude = 0f
        invalidate()
    }

    fun currentState(): State = state

    fun setAmplitude(level: Float) {
        if (state != State.RECORDING) return
        amplitude = level.coerceIn(0f, 1f)
        for (i in 0 until BAR_COUNT - 1) history[i] = history[i + 1]
        history[BAR_COUNT - 1] = amplitude
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (state == State.COLLAPSED) {
            drawCollapsed(canvas, w, h)
            return
        }
        drawExpanded(canvas, w, h)
        if (state == State.RECORDING || state == State.TRANSCRIBING || state == State.AI) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawCollapsed(canvas: Canvas, w: Float, h: Float) {
        val lineW = dp(5f)
        val lineH = minOf(h * 0.72f, dp(56f))
        val x = if (edge == Edge.LEFT) dp(2f) else w - dp(2f) - lineW
        val top = (h - lineH) / 2f
        fillPaint.color = accentColor()
        fillPaint.alpha = 128 // 50% de transparencia
        rect.set(x, top, x + lineW, top + lineH)
        canvas.drawRoundRect(rect, lineW / 2f, lineW / 2f, fillPaint)
        fillPaint.alpha = 255
    }

    private fun drawExpanded(canvas: Canvas, w: Float, h: Float) {
        val bg = backgroundColor()
        fillPaint.color = bg
        rect.set(dp(1f), dp(1f), w - dp(1f), h - dp(1f))
        canvas.drawRoundRect(rect, dp(13f), dp(13f), fillPaint)

        strokePaint.color = borderColor()
        strokePaint.alpha = 190
        strokePaint.strokeWidth = dp(1.2f)
        canvas.drawRoundRect(rect, dp(13f), dp(13f), strokePaint)

        when (state) {
            State.OK -> Unit // sin icono: solo el fondo verde y el colapso automatico
            State.ERROR -> drawCross(canvas, w, h)
            State.AI -> drawAiBadge(canvas, w, h)
            State.RECORDING -> drawWaveCentered(canvas, w / 2f, h / 2f, dp(36f))
            State.TRANSCRIBING -> drawDotsCentered(canvas, w / 2f, h / 2f, dp(26f))
            State.IDLE -> {
                drawMic(canvas, micCenterX(w), h / 2f, dp(13f))
                drawCollapseHandle(canvas, w, h)
            }
            State.COLLAPSED -> Unit
        }
    }

    private fun drawAiBadge(canvas: Canvas, w: Float, h: Float) {
        textPaint.color = Color.WHITE
        textPaint.alpha = 235
        textPaint.textSize = dp(12f)
        val x = w / 2f
        val baseline = h / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText("AI", x, baseline, textPaint)
        // Pequeño pulso bajo el texto.
        val phase = (SystemClock.uptimeMillis() % 1200L) / 1200f
        fillPaint.color = Color.WHITE
        fillPaint.alpha = (90 + 150 * (1f - kotlin.math.abs(phase * 2f - 1f))).toInt().coerceIn(60, 240)
        canvas.drawCircle(x, h / 2f + dp(7f), dp(1.8f), fillPaint)
        fillPaint.alpha = 255
    }

    private fun micCenterX(w: Float): Float {
        return w / 2f
    }

    private fun waveStartX(w: Float): Float {
        return if (edge == Edge.LEFT) dp(48f) else w - dp(48f)
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        strokePaint.color = if (selectionReady) Color.rgb(196, 181, 253) else iconColor()
        strokePaint.alpha = 245
        strokePaint.strokeWidth = dp(1.7f)

        val bodyW = radius * 0.46f
        val top = cy - radius * 0.62f
        val bottom = cy + radius * 0.22f
        rect.set(cx - bodyW / 2f, top, cx + bodyW / 2f, bottom)
        canvas.drawRoundRect(rect, bodyW / 2f, bodyW / 2f, strokePaint)

        rect.set(cx - bodyW * 0.95f, top + radius * 0.18f, cx + bodyW * 0.95f, top + radius * 0.95f)
        canvas.drawArc(rect, 0f, 180f, false, strokePaint)

        val stemTop = cy + radius * 0.30f
        val stemBottom = cy + radius * 0.48f
        canvas.drawLine(cx, stemTop, cx, stemBottom, strokePaint)
        canvas.drawLine(cx - radius * 0.26f, stemBottom, cx + radius * 0.26f, stemBottom, strokePaint)
    }

    private fun drawWave(canvas: Canvas, startX: Float, cy: Float, span: Float) {
        strokePaint.color = iconColor()
        strokePaint.alpha = 230
        strokePaint.strokeWidth = dp(1.7f)
        val gap = span / BAR_COUNT
        val direction = if (edge == Edge.LEFT) 1f else -1f
        for (i in 0 until BAR_COUNT) {
            val x = startX + direction * (i + 0.5f) * gap
            val bar = dp(2f) + history[i] * dp(9f)
            canvas.drawLine(x, cy - bar, x, cy + bar, strokePaint)
        }
    }

    private fun drawDots(canvas: Canvas, startX: Float, cy: Float, span: Float) {
        fillPaint.color = iconColor()
        fillPaint.alpha = 230
        val gap = span / 3f
        val direction = if (edge == Edge.LEFT) 1f else -1f
        val phase = (SystemClock.uptimeMillis() % 1200L) / 1200f
        for (i in 0 until 3) {
            val alpha = (90 + 150 * ((phase + i * 0.25f) % 1f)).toInt().coerceIn(60, 240)
            fillPaint.alpha = alpha
            val x = startX + direction * (i + 0.5f) * gap
            canvas.drawCircle(x, cy, dp(2.2f), fillPaint)
        }
        fillPaint.alpha = 255
    }

    private fun drawWaveCentered(canvas: Canvas, cx: Float, cy: Float, span: Float) {
        strokePaint.color = iconColor()
        strokePaint.alpha = 230
        strokePaint.strokeWidth = dp(2.2f)
        val gap = span / BAR_COUNT
        for (i in 0 until BAR_COUNT) {
            val x = cx + (i - (BAR_COUNT - 1) / 2f) * gap
            val bar = dp(2f) + history[i] * dp(13f)
            canvas.drawLine(x, cy - bar, x, cy + bar, strokePaint)
        }
    }

    private fun drawDotsCentered(canvas: Canvas, cx: Float, cy: Float, span: Float) {
        fillPaint.color = iconColor()
        val gap = span / 3f
        val phase = (SystemClock.uptimeMillis() % 1200L) / 1200f
        for (i in 0 until 3) {
            val x = cx + (i - 1) * gap
            val alpha = (90 + 150 * ((phase + i * 0.25f) % 1f)).toInt().coerceIn(60, 240)
            fillPaint.alpha = alpha
            canvas.drawCircle(x, cy, dp(2.6f), fillPaint)
        }
        fillPaint.alpha = 255
    }

    private fun drawCheck(canvas: Canvas, w: Float, h: Float) {
        strokePaint.color = Color.WHITE
        strokePaint.alpha = 255
        strokePaint.strokeWidth = dp(2.6f)
        val cx = w / 2f
        val cy = h / 2f
        path.reset()
        path.moveTo(cx - dp(10f), cy + dp(0.5f))
        path.lineTo(cx - dp(2f), cy + dp(8f))
        path.lineTo(cx + dp(11f), cy - dp(8f))
        canvas.drawPath(path, strokePaint)
    }

    private fun drawCross(canvas: Canvas, w: Float, h: Float) {
        strokePaint.color = Color.WHITE
        strokePaint.alpha = 255
        strokePaint.strokeWidth = dp(2.4f)
        val cx = w / 2f
        val cy = h / 2f
        val d = dp(8f)
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint)
        canvas.drawLine(cx + d, cy - d, cx - d, cy + d, strokePaint)
    }

    private fun drawCollapseHandle(canvas: Canvas, w: Float, h: Float) {
        strokePaint.color = Color.WHITE
        strokePaint.alpha = 110
        strokePaint.strokeWidth = dp(1.5f)
        val cy = h / 2f
        val innerX = if (edge == Edge.LEFT) w - dp(9f) else dp(9f)
        val dir = if (edge == Edge.LEFT) -1f else 1f
        path.reset()
        path.moveTo(innerX - dir * dp(3f), cy - dp(4f))
        path.lineTo(innerX + dir * dp(2f), cy)
        path.lineTo(innerX - dir * dp(3f), cy + dp(4f))
        canvas.drawPath(path, strokePaint)
    }

    private fun backgroundColor(): Int = when (state) {
        State.RECORDING -> 0x807F1D1D.toInt()
        State.TRANSCRIBING, State.AI -> 0x80784A00.toInt()
        State.OK -> 0x8014532E.toInt()
        State.ERROR -> 0x807F1D1D.toInt()
        else -> 0x800B1220.toInt()
    }

    private fun borderColor(): Int = when (state) {
        State.RECORDING, State.ERROR -> 0xFFFCA5A5.toInt()
        State.TRANSCRIBING, State.AI -> 0xFFFDE68A.toInt()
        State.OK -> 0xFF86EFAC.toInt()
        State.IDLE -> if (selectionReady) 0xFFC4B5FD.toInt() else 0xFF38BDF8.toInt()
        else -> 0xFF38BDF8.toInt()
    }

    private fun accentColor(): Int = when (state) {
        State.RECORDING, State.ERROR -> 0xFFEF4444.toInt()
        State.TRANSCRIBING, State.AI -> 0xFFF59E0B.toInt()
        State.OK -> 0xFF22C55E.toInt()
        State.IDLE -> if (selectionReady) 0xFFC4B5FD.toInt() else 0xFF38BDF8.toInt()
        else -> 0xFF38BDF8.toInt()
    }

    private fun iconColor(): Int = Color.WHITE

    private fun dp(value: Float): Float = value * density

    companion object {
        private const val BAR_COUNT = 5
    }
}
