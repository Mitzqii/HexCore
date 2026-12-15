package com.mitz.hexcore

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * O "AssistiveTouch" hexagonal. Desenho estático (zero CPU parado),
 * arrasta com o dedo, gruda na borda e fica translúcido quando ocioso.
 */
@SuppressLint("ViewConstructor")
class FloatingHexButton(context: Context, private val sizePx: Int) : View(context) {

    interface Listener {
        fun onTap()
        fun onLongPress()
        fun onDrag(x: Int, y: Int)
        fun onDragEnd()
        fun currentPos(): Pair<Int, Int>
    }

    var listener: Listener? = null
    var palette = Palette(Prefs.PRESETS[0].primary, Prefs.PRESETS[0].secondary)
        set(v) { field = v; invalidate() }
    var idleAlpha = 0.55f

    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val outer = Path()
    private val inner = Path()
    private val core = Path()
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var longFired = false
    private val fade = Runnable { animate().alpha(idleAlpha).setDuration(400).start() }
    private val longPress = Runnable {
        if (!dragging) {
            longFired = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener?.onLongPress()
        }
    }

    init {
        val c = sizePx / 2f
        val r = sizePx * 0.42f
        hex(outer, c, c, r)
        hex(inner, c, c, r * 0.64f)
        hex(core, c, c, r * 0.27f)
    }

    private fun hex(p: Path, cx: Float, cy: Float, r: Float) {
        p.reset()
        for (i in 0 until 6) {
            val a = Math.toRadians(60.0 * i)
            val x = cx + (cos(a) * r).toFloat()
            val y = cy + (sin(a) * r).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
    }

    override fun onDraw(c: Canvas) {
        val pal = palette
        pStroke.strokeWidth = 5 * dp
        pStroke.color = pal.a(pal.primary, 70)
        c.drawPath(outer, pStroke)
        pFill.color = Color.argb(215, 4, 6, 10)
        c.drawPath(outer, pFill)
        pStroke.strokeWidth = 1.7f * dp
        pStroke.color = pal.primary
        c.drawPath(outer, pStroke)
        pStroke.strokeWidth = 1f * dp
        pStroke.color = pal.a(pal.primary, 130)
        c.drawPath(inner, pStroke)
        pFill.color = pal.secondary
        c.drawPath(core, pFill)
        // barrinha no topo
        val cx = sizePx / 2f
        val top = sizePx / 2f - sizePx * 0.42f * 0.866f + 2.5f * dp
        pStroke.strokeWidth = 2.4f * dp
        pStroke.color = pal.secondary
        c.drawLine(cx - sizePx * 0.08f, top, cx + sizePx * 0.08f, top, pStroke)
    }

    fun wake() {
        removeCallbacks(fade)
        animate().cancel()
        alpha = 1f
        postDelayed(fade, 2500)
    }

    fun hideForMenu() {
        removeCallbacks(fade)
        animate().cancel()
        animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).rotation(60f).setDuration(160).start()
    }

    fun showAfterMenu() {
        animate().cancel()
        animate().alpha(1f).scaleX(1f).scaleY(1f).rotation(0f).setDuration(220)
            .withEndAction { postDelayed(fade, 2500) }.start()
    }

    fun hideInstant() {
        removeCallbacks(fade)
        animate().cancel()
        alpha = 0f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                wake()
                downRawX = e.rawX; downRawY = e.rawY
                val (x, y) = listener?.currentPos() ?: (0 to 0)
                startX = x; startY = y
                dragging = false
                longFired = false
                animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).start()
                postDelayed(longPress, 550)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downRawX
                val dy = e.rawY - downRawY
                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                    dragging = true
                    removeCallbacks(longPress)
                }
                if (dragging) listener?.onDrag(startX + dx.toInt(), startY + dy.toInt())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                if (dragging) {
                    listener?.onDragEnd(); wake()
                } else if (!longFired && e.actionMasked == MotionEvent.ACTION_UP) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    listener?.onTap()          // o serviço esconde o botão e abre o menu
                } else {
                    wake()
                }
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(fade)
        removeCallbacks(longPress)
    }
}
