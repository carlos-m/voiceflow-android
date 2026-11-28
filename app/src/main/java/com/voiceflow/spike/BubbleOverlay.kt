package com.voiceflow.spike

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Indicador anclado a un borde, estilo Windows:
 *
 * - Colapsado: linea fina en el borde, 50% transparente. Al tocarla se expande.
 * - Expandido: rectangulo/pastilla con micro, onda o estado. Un chevron lo vuelve a ocultar.
 * - Arrastre vertical; si se arrastra al otro lado, se ancla al borde izquierdo/derecho.
 * - El panel de log sigue disponible con long-press.
 */
class BubbleOverlay(
    private val service: AccessibilityService,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(service).scaledTouchSlop

    private val collapsedW = dp(28)
    private val collapsedH = dp(76)
    private val expandedW = dp(64)
    private val expandedH = dp(40)

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var edge = if (Prefs.pillEdge(service).equals("left", ignoreCase = true)) {
        BubbleView.Edge.LEFT
    } else {
        BubbleView.Edge.RIGHT
    }
    private var collapsed = true
    private var operationalState = BubbleView.State.IDLE
    private var selectionReady = false

    private var logView: TextView? = null
    private var logParams: WindowManager.LayoutParams? = null
    private var logVisible = false

    private var statusView: TextView? = null
    private var statusParams: WindowManager.LayoutParams? = null

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false
    private var longPressFired = false
    private var downAt = 0L

    private val longPressRunnable = Runnable {
        longPressFired = true
        if (collapsed) expand()
        onLongPress()
    }

    private val hideStatusRunnable = Runnable {
        statusView?.visibility = View.GONE
    }

    private val collapseRunnable = Runnable {
        // Ya no se colapsa solo; solo se usa para pasar de ERROR a IDLE sin cerrar.
        if (!collapsed) {
            operationalState = BubbleView.State.IDLE
            bubble?.setState(BubbleView.State.IDLE)
        }
    }

    fun show() {
        if (bubble != null) return
        collapsed = !Prefs.pillOpen(service)
        operationalState = BubbleView.State.IDLE
        val initialState = if (collapsed) BubbleView.State.COLLAPSED else BubbleView.State.IDLE
        val view = BubbleView(service).apply {
            setEdge(this@BubbleOverlay.edge)
            setState(initialState)
            setSelectionReady(selectionReady)
            setOnTouchListener { _, event -> handleTouch(event) }
        }
        val params = WindowManager.LayoutParams(
            collapsedW,
            collapsedH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        bubble = view
        bubbleParams = params
        applyLayout(initial = true)
        try {
            wm.addView(view, params)
            applyLayout()
            SpikeLog.log("Indicador mostrado (${if (edge == BubbleView.Edge.LEFT) "izquierda" else "derecha"})")
        } catch (t: Throwable) {
            bubble = null
            bubbleParams = null
            SpikeLog.log("ERROR al mostrar el indicador: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        hideStatusNow()
        bubble?.let { runCatching { wm.removeView(it) } }
        logView?.let { runCatching { wm.removeView(it) } }
        statusView?.let { runCatching { wm.removeView(it) } }
        bubble = null
        bubbleParams = null
        logView = null
        logParams = null
        statusView = null
        statusParams = null
        logVisible = false
    }

    fun setState(state: BubbleView.State) {
        postToMain {
            if (bubble == null) return@postToMain
            when (state) {
                BubbleView.State.COLLAPSED -> collapse()
                BubbleView.State.RECORDING, BubbleView.State.TRANSCRIBING, BubbleView.State.AI -> {
                    expand()
                    operationalState = state
                    bubble?.setState(state)
                    handler.removeCallbacks(collapseRunnable)
                }
                BubbleView.State.OK -> {
                    expand()
                    operationalState = BubbleView.State.OK
                    bubble?.setState(BubbleView.State.OK)
                    handler.removeCallbacks(collapseRunnable)
                }
                BubbleView.State.ERROR -> {
                    expand()
                    operationalState = BubbleView.State.ERROR
                    bubble?.setState(BubbleView.State.ERROR)
                    handler.removeCallbacks(collapseRunnable)
                    // Tras un error vuelve al micro, sin cerrar.
                    handler.postDelayed(collapseRunnable, 2_500)
                }
                BubbleView.State.IDLE -> {
                    handler.removeCallbacks(collapseRunnable)
                    operationalState = BubbleView.State.IDLE
                    if (!collapsed) bubble?.setState(BubbleView.State.IDLE)
                }
            }
        }
    }

    fun isShowing(): Boolean = bubble != null

    fun setSelectionReady(ready: Boolean) {
        postToMain {
            if (selectionReady == ready) return@postToMain
            selectionReady = ready
            bubble?.setSelectionReady(ready)
        }
    }

    fun setAmplitude(level: Float) {
        bubble?.setAmplitude(level)
    }

    fun expand() {
        if (bubble == null || !collapsed) return
        collapsed = false
        Prefs.setPillOpen(service, true)
        if (operationalState == BubbleView.State.COLLAPSED ||
            operationalState == BubbleView.State.OK ||
            operationalState == BubbleView.State.ERROR
        ) {
            operationalState = BubbleView.State.IDLE
        }
        bubble?.setState(operationalState)
        applyLayout()
    }

    fun collapse() {
        if (bubble == null || collapsed) return
        if (operationalState == BubbleView.State.RECORDING ||
            operationalState == BubbleView.State.TRANSCRIBING ||
            operationalState == BubbleView.State.AI
        ) {
            return
        }
        collapsed = true
        Prefs.setPillOpen(service, false)
        handler.removeCallbacks(collapseRunnable)
        operationalState = BubbleView.State.IDLE
        bubble?.setState(BubbleView.State.COLLAPSED)
        applyLayout()
        hideStatusNow()
        hideLog()
    }

    fun showStatus(message: String, durationMs: Long = 4_500) {
        postToMain {
            if (bubble == null) return@postToMain
            val view = statusView ?: createStatusView().also {
                statusView = it
                val params = overlayParams(dp(260), WindowManager.LayoutParams.WRAP_CONTENT)
                statusParams = params
                runCatching { wm.addView(it, params) }
                    .onFailure { t -> SpikeLog.log("ERROR status overlay: ${t.message}") }
            }
            view.text = message
            view.visibility = View.VISIBLE
            positionAuxViews()
            handler.removeCallbacks(hideStatusRunnable)
            handler.postDelayed(hideStatusRunnable, durationMs)
        }
    }

    fun refreshLog() {
        postToMain {
            val view = logView ?: return@postToMain
            view.text = SpikeLog.lines.value.takeLast(10).joinToString("\n")
        }
    }

    fun toggleLog() {
        postToMain {
            if (logVisible) {
                hideLog()
            } else {
                if (collapsed) expand()
                showLog()
            }
        }
    }

    private fun showLog() {
        val view = logView ?: createLogView().also {
            logView = it
            val params = overlayParams(dp(320), WindowManager.LayoutParams.WRAP_CONTENT)
            logParams = params
            runCatching { wm.addView(it, params) }
                .onFailure { t -> SpikeLog.log("ERROR log overlay: ${t.message}") }
        }
        view.text = SpikeLog.lines.value.takeLast(10).joinToString("\n")
        view.visibility = View.VISIBLE
        logVisible = true
        hideStatusNow()
        positionAuxViews()
    }

    private fun hideLog() {
        logView?.visibility = View.GONE
        logVisible = false
    }

    private fun hideStatusNow() {
        handler.removeCallbacks(hideStatusRunnable)
        statusView?.visibility = View.GONE
    }

    private fun createLogView(): TextView {
        return TextView(service).apply {
            setTextColor(0xFFE2E8F0.toInt())
            textSize = 9f
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = panelBackground()
            maxLines = 16
            setTextIsSelectable(false)
        }
    }

    private fun createStatusView(): TextView {
        return TextView(service).apply {
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 11f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = panelBackground()
            maxLines = 3
        }
    }

    private fun panelBackground(): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(0xF20B1220.toInt())
            setStroke(dp(1), 0x8838BDF8.toInt())
        }
    }

    private fun overlayParams(width: Int, height: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        val params = bubbleParams ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                moved = false
                longPressFired = false
                downAt = System.currentTimeMillis()
                handler.postDelayed(longPressRunnable, 600)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                    moved = true
                    handler.removeCallbacks(longPressRunnable)
                }
                val bounds = screenBounds()
                val newEdge = if (event.rawX < bounds.width() / 2f) {
                    BubbleView.Edge.LEFT
                } else {
                    BubbleView.Edge.RIGHT
                }
                if (newEdge != edge) {
                    edge = newEdge
                    bubble?.setEdge(edge)
                }
                params.width = if (collapsed) collapsedW else expandedW
                params.x = if (edge == BubbleView.Edge.LEFT) 0 else max(0, bounds.width() - params.width)
                params.y = (startY + dy.toInt()).coerceIn(dp(8), max(dp(8), bounds.height() - params.height))
                runCatching { wm.updateViewLayout(bubble, params) }
                positionAuxViews()
                return true
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                val duration = System.currentTimeMillis() - downAt
                if (!moved && !longPressFired && duration < 800) {
                    val view = bubble
                    when {
                        collapsed -> expand()
                        operationalState == BubbleView.State.OK ||
                            operationalState == BubbleView.State.ERROR -> {
                            // Al tocar el resultado, volver al micro en vez de esconderlo.
                            setState(BubbleView.State.IDLE)
                        }
                        operationalState == BubbleView.State.RECORDING -> onTap()
                        operationalState == BubbleView.State.IDLE -> {
                            if (view != null && isCollapseZone(event.x, view.width)) {
                                collapse()
                            } else {
                                onTap()
                            }
                        }
                        // TRANSCRIBING / AI: no hacer nada; no añadir mensajes.
                    }
                }
                Prefs.setPillEdge(service, if (edge == BubbleView.Edge.LEFT) "left" else "right")
                Prefs.savePillY(service, params.y)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                return true
            }
        }
        return false
    }

    private fun isCollapseZone(x: Float, viewWidth: Int): Boolean {
        if (operationalState != BubbleView.State.IDLE) return false
        return if (edge == BubbleView.Edge.LEFT) {
            x >= viewWidth - dp(24)
        } else {
            x <= dp(24)
        }
    }

    private fun applyLayout(initial: Boolean = false) {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        val bounds = screenBounds()
        val width = if (collapsed) collapsedW else expandedW
        val height = if (collapsed) collapsedH else expandedH
        params.width = width
        params.height = height
        params.x = if (edge == BubbleView.Edge.LEFT) 0 else max(0, bounds.width() - width)

        if (initial) {
            val saved = Prefs.pillY(service)
            params.y = if (saved >= 0) saved else (bounds.height() * 0.55f).toInt()
        }
        params.y = params.y.coerceIn(dp(8), max(dp(8), bounds.height() - height - dp(8)))
        view.setEdge(edge)
        if (initial) {
            runCatching { wm.updateViewLayout(view, params) }
        } else {
            runCatching { wm.updateViewLayout(view, params) }
        }
        applyGestureExclusion()
        positionAuxViews()
    }

    /** Evita que el gesto de "atras" del sistema se coma el toque en la linea del borde. */
    private fun applyGestureExclusion() {
        if (Build.VERSION.SDK_INT < 29) return
        val view = bubble ?: return
        runCatching {
            val w = view.width.coerceAtLeast(1)
            val h = view.height.coerceAtLeast(1)
            view.systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
        }
    }

    private fun positionAuxViews() {
        val bp = bubbleParams ?: return
        val bounds = screenBounds()
        val pillWidth = if (collapsed) collapsedW else expandedW
        val belowY = bp.y + (if (collapsed) collapsedH else expandedH) + dp(8)
        val sideX = if (edge == BubbleView.Edge.LEFT) {
            pillWidth + dp(8)
        } else {
            max(0, bounds.width() - pillWidth - dp(8) - dp(320))
        }
        logParams?.let { lp ->
            lp.x = sideX
            lp.y = belowY.coerceIn(0, max(0, bounds.height() - dp(120)))
            logView?.let { runCatching { wm.updateViewLayout(it, lp) } }
        }
        statusParams?.let { sp ->
            val statusWidth = dp(260)
            sp.x = if (edge == BubbleView.Edge.LEFT) {
                (pillWidth + dp(8)).coerceAtMost(max(0, bounds.width() - statusWidth))
            } else {
                max(0, bounds.width() - pillWidth - dp(8) - statusWidth)
            }
            sp.y = belowY.coerceIn(0, max(0, bounds.height() - dp(60)))
            statusView?.let { runCatching { wm.updateViewLayout(it, sp) } }
        }
    }

    fun onConfigurationChanged() {
        postToMain { applyLayout() }
    }

    private fun screenBounds(): Rect {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect(wm.maximumWindowMetrics.bounds)
        } else {
            val dm = service.resources.displayMetrics
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun postToMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            handler.post(block)
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
