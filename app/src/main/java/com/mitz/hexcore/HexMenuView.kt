package com.mitz.hexcore

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * O menu inteiro é UMA View desenhada à mão no Canvas: sem layouts aninhados, sem alocar
 * objetos por frame. Anima a 60fps só durante abrir/fechar; parado, cai pra ~30fps.
 * Em editMode vira a "prévia" clicável da tela de configuração.
 */
@SuppressLint("ViewConstructor")
class HexMenuView(context: Context, private val editMode: Boolean = false) : View(context) {

    interface Listener {
        fun onSlotTap(index: Int, slot: Slot)
        fun onSlotLongPress(index: Int, slot: Slot) {}
        fun onCenterTap() {}
        fun onCenterLongPress() {}
        fun onDismissRequest() {}
        fun onClosed() {}
    }

    var listener: Listener? = null
    var data: QuickActions? = null

    private val dp = resources.displayMetrics.density
    private val spx = dp * resources.configuration.fontScale.coerceAtMost(1.15f)
    private val fBold = resources.getFont(R.font.orbitron_bold)
    private val fBlack = resources.getFont(R.font.orbitron_black)
    private val fMono = resources.getFont(R.font.sharetech_mono)

    // ---------- configuração ----------
    private var slots: Array<Slot> = Array(Prefs.SLOT_COUNT) { Slot.EMPTY }
    private var pal = Palette(Prefs.PRESETS[0].primary, Prefs.PRESETS[0].secondary)
    private var tint = true
    private val icons = arrayOfNulls<Bitmap>(Prefs.SLOT_COUNT)
    private val labels = Array(Prefs.SLOT_COUNT) { "" }
    private var loadGen = 0

    // ---------- geometria ----------
    private var hr = 0f                  // raio de espaçamento da colmeia
    private var rr = 0f                  // raio desenhado (com folga)
    private val sx = FloatArray(19)      // 0 = núcleo, 1..18 = slots
    private val sy = FloatArray(19)
    private val hexPath = Path()
    private val hexInner = Path()
    private val unitHex = Path()
    private val panel = RectF()
    private val panelPath = Path()
    private val tmpRect = RectF()
    private val iconRect = RectF()
    private var maxDim = 0f

    // ---------- pintura ----------
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.MITER }
    private val pGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val pIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val pDash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = fMono; textAlign = Paint.Align.CENTER; letterSpacing = 0.08f
    }
    private val pMono = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fMono; letterSpacing = 0.06f }
    private val pClock = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fBold }
    private val pNum = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fBold; textAlign = Paint.Align.CENTER }
    private val pSig = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fBlack; textSkewX = -0.22f; letterSpacing = 0.04f }
    private val pSigGhost = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fBlack; textSkewX = -0.22f; letterSpacing = 0.04f }
    private val pBmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pBg = Paint()
    private val pGrid = Paint()
    private val pScan = Paint()
    private val pVignette = Paint()
    private val pBeam = Paint()
    private val gridMatrix = Matrix()

    // ---------- animação ----------
    private var animDir = 0              // 1 abrindo, -1 fechando, 0 parado
    private var animStart = 0L
    private var closeFrom = 1f
    private var prog = 0f
    private var originX = 0f
    private var originY = 0f
    private val t0 = SystemClock.uptimeMillis()
    private var frame = 0
    private val tick = Runnable { invalidate() }

    val isOpen get() = prog > 0f && animDir != -1

    // ---------- texto do HUD ----------
    private val cal = Calendar.getInstance()
    private val dateFmt = SimpleDateFormat("EEE dd MMM yyyy", Locale("pt", "BR"))
    private var lastSec = -1L
    private var hhmm = "--:--"
    private var secs = "00"
    private var dateStr = ""
    private var hexNoise = "0x00000000"
    private var lastNoise = 0L
    private var recLabel = "REC 00:00"
    private var linkLine = "LINK ▸ ESTÁVEL"
    private val sig = "Mitz 7k"
    private var sigW = 0f

    // ---------- toque ----------
    private var pressed = -1
    private var downOutside = false
    private var longFired = false
    private val longPress = Runnable {
        val o = pressed
        if (o >= 0) {
            longFired = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (o == 0) listener?.onCenterLongPress() else listener?.onSlotLongPress(o - 1, slots[o - 1])
            pressed = -1
            invalidate()
        }
    }

    init {
        applyConfig(Prefs.slots(context), Prefs.palette(context), Prefs.tintIcons(context))
    }

    // =====================================================================
    // API pública
    // =====================================================================

    fun reloadFromPrefs() = applyConfig(Prefs.slots(context), Prefs.palette(context), Prefs.tintIcons(context))

    fun applyConfig(newSlots: Array<Slot>, palette: Palette, tintIcons: Boolean) {
        slots = newSlots
        pal = palette
        tint = tintIcons
        for (i in slots.indices) {
            val s = slots[i]
            labels[i] = when (s.type) {
                'A' -> s.action?.label ?: "?"
                'I' -> s.info?.label ?: "?"
                'P' -> "···"
                else -> if (editMode) "VAZIO" else ""
            }
        }
        rebuildPaints()
        if (width > 0) rebuildShaders(width, height)
        loadAppIcons()
        invalidate()
    }

    fun open(fromX: Float, fromY: Float) {
        originX = fromX; originY = fromY
        animDir = 1
        animStart = SystemClock.uptimeMillis()
        prog = 0f
        lastSec = -1
        removeCallbacks(tick)
        invalidate()
    }

    fun close(instant: Boolean = false) {
        if (instant || prog <= 0f) {
            prog = 0f; animDir = 0
            listener?.onClosed()
            return
        }
        closeFrom = prog
        animDir = -1
        animStart = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Usado na prévia: replay da animação de abertura a partir do centro. */
    fun replay() = open(width / 2f, height / 2f)

    // =====================================================================
    // Configuração de pintura / geometria (só quando muda algo, nunca por frame)
    // =====================================================================

    private fun rebuildPaints() {
        pDash.pathEffect = DashPathEffect(floatArrayOf(3 * dp, 4 * dp), 0f)
        pClock.setShadowLayer(10 * dp, 0f, 0f, pal.a(pal.primary, 170))
        pNum.setShadowLayer(6 * dp, 0f, 0f, pal.a(pal.primary, 140))
        val r = Color.red(pal.primary) / 255f
        val g = Color.green(pal.primary) / 255f
        val b = Color.blue(pal.primary) / 255f
        val k = 1.35f
        pBmp.colorFilter = if (!tint) null else ColorMatrixColorFilter(
            floatArrayOf(
                r * 0.299f * k, r * 0.587f * k, r * 0.114f * k, 0f, 0f,
                g * 0.299f * k, g * 0.587f * k, g * 0.114f * k, 0f, 0f,
                b * 0.299f * k, b * 0.587f * k, b * 0.114f * k, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layoutGeometry(w, h)
        rebuildShaders(w, h)
        if (editMode && oldw == 0) replay()
    }

    private fun layoutGeometry(w: Int, h: Int) {
        val margin = 12 * dp
        maxDim = max(w, h).toFloat() * 1.25f
        val cx: Float
        val cy: Float
        if (editMode) {
            hr = min((w - 2 * margin) / 8f, (h - 2 * margin) / 8.66f)
            cx = w / 2f; cy = h / 2f
        } else {
            val top = 40 * dp
            val panelH = 112 * dp
            val bottomReserve = 84 * dp
            val gridTop = top + panelH + 14 * dp
            val availH = h - gridTop - bottomReserve
            hr = min((w - 2 * margin) / 8f, availH / 8.66f).coerceAtLeast(18 * dp)
            cx = w / 2f
            cy = gridTop + availH / 2f
            val pw = min(w - 2 * margin, max(hr * 8f, 300 * dp))
            panel.set(cx - pw / 2f, top, cx + pw / 2f, top + panelH)
            val cut = 14 * dp
            panelPath.reset()
            panelPath.moveTo(panel.left + cut, panel.top)
            panelPath.lineTo(panel.right, panel.top)
            panelPath.lineTo(panel.right, panel.bottom - cut)
            panelPath.lineTo(panel.right - cut, panel.bottom)
            panelPath.lineTo(panel.left, panel.bottom)
            panelPath.lineTo(panel.left, panel.top + cut)
            panelPath.close()
        }
        rr = hr * 0.93f
        sx[0] = cx; sy[0] = cy
        val s3 = sqrt(3f)
        for (k in 0 until 6) {                       // anel interno
            val a = Math.toRadians(-90.0 + 60.0 * k)
            sx[1 + k] = cx + (cos(a) * s3 * hr).toFloat()
            sy[1 + k] = cy + (sin(a) * s3 * hr).toFloat()
        }
        for (j in 0 until 12) {                      // anel externo: canto, meio, canto...
            val c = j / 2
            val (ang, dist) = if (j % 2 == 0) (-90.0 + 60.0 * c) to (2 * s3 * hr) else (-60.0 + 60.0 * c) to (3f * hr)
            val a = Math.toRadians(ang)
            sx[7 + j] = cx + (cos(a) * dist).toFloat()
            sy[7 + j] = cy + (sin(a) * dist).toFloat()
        }
        buildHex(hexPath, rr)
        buildHex(hexInner, rr * 0.8f)
        buildHex(unitHex, 1f)
    }

    private fun buildHex(p: Path, r: Float) {
        p.reset()
        for (i in 0 until 6) {
            val a = Math.toRadians(60.0 * i)
            val x = (cos(a) * r).toFloat()
            val y = (sin(a) * r).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (editMode || w == 0 || h == 0) return
        // trama de hexágonos do fundo (1 tile, repetido pela GPU)
        val g = 15 * dp
        val tw = (3 * g).toInt().coerceAtLeast(1)
        val th = (sqrt(3f) * g).toInt().coerceAtLeast(1)
        val tile = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val tc = Canvas(tile)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1f; color = pal.a(pal.primary, 34)
        }
        val tmp = Path()
        val pts = arrayOf(0f to 0f, 1.5f * g to th / 2f, tw.toFloat() to 0f, 0f to th.toFloat(), tw.toFloat() to th.toFloat())
        for ((x, y) in pts) {
            buildHex(tmp, g * 0.92f); tmp.offset(x, y); tc.drawPath(tmp, tp)
        }
        pGrid.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)

        val scan = Bitmap.createBitmap(1, 3, Bitmap.Config.ARGB_8888)
        scan.setPixel(0, 0, Color.argb(80, 0, 0, 0))
        pScan.shader = BitmapShader(scan, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)

        pVignette.shader = RadialGradient(
            w / 2f, h / 2f, max(w, h) * 0.75f,
            intArrayOf(Color.TRANSPARENT, Color.argb(215, 0, 0, 0)), floatArrayOf(0.35f, 1f), Shader.TileMode.CLAMP
        )
        pBeam.shader = LinearGradient(
            0f, 0f, 0f, 70 * dp,
            intArrayOf(Color.TRANSPARENT, pal.a(pal.primary, 70), Color.TRANSPARENT), null, Shader.TileMode.CLAMP
        )

        pSig.textSize = 24 * spx
        sigW = pSig.measureText(sig)
        pSig.shader = LinearGradient(0f, 0f, sigW, 0f, pal.primary, pal.secondary, Shader.TileMode.CLAMP)
        pSigGhost.textSize = pSig.textSize
    }

    // =====================================================================
    // Desenho
    // =====================================================================

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val t = (now - t0) / 1000f
        frame++

        when (animDir) {
            1 -> {
                prog = ((now - animStart) / OPEN_MS).coerceAtMost(1f)
                if (prog >= 1f) animDir = 0
            }
            -1 -> {
                prog = (closeFrom - (now - animStart) / CLOSE_MS).coerceAtLeast(0f)
                if (prog <= 0f) {
                    animDir = 0
                    post { listener?.onClosed() }
                    return
                }
            }
        }
        if (prog <= 0f && !editMode) return

        updateClock()

        if (!editMode) drawBackground(c, t)
        if (!editMode && animDir == 1) drawRipple(c)

        // anel decorativo gigante girando atrás da colmeia
        val gp = cubicOut((prog / 0.6f).coerceIn(0f, 1f))
        pDash.color = pal.a(pal.primary, (60 * gp).toInt())
        pDash.strokeWidth = 1.2f * dp
        c.save()
        c.rotate(t * 6f, sx[0], sy[0])
        c.drawCircle(sx[0], sy[0], hr * 4.55f * (0.7f + 0.3f * gp), pDash)
        c.restore()
        pStroke.color = pal.a(pal.secondary, (90 * gp).toInt())
        pStroke.strokeWidth = 2.5f * dp
        tmpRect.set(sx[0] - hr * 4.8f, sy[0] - hr * 4.8f, sx[0] + hr * 4.8f, sy[0] + hr * 4.8f)
        c.drawArc(tmpRect, -t * 14f, 24f, false, pStroke)
        c.drawArc(tmpRect, 180f - t * 14f, 24f, false, pStroke)

        for (o in 18 downTo 0) drawHex(c, o, t)

        if (!editMode) {
            drawPanel(c, t)
            drawFooter(c, t)
        }

        if (animDir != 0) {
            postInvalidateOnAnimation()
        } else {
            removeCallbacks(tick)
            postDelayed(tick, if (editMode) 50L else 33L)
        }
    }

    private fun drawBackground(c: Canvas, t: Float) {
        val a = cubicOut((prog / 0.35f).coerceIn(0f, 1f))
        val w = width.toFloat(); val h = height.toFloat()
        pBg.color = Color.argb((205 * a).toInt(), 2, 3, 6)
        c.drawRect(0f, 0f, w, h, pBg)
        gridMatrix.setTranslate(0f, (t * 6f * dp) % (sqrt(3f) * 15 * dp * 4))
        pGrid.shader?.setLocalMatrix(gridMatrix)
        pGrid.alpha = (255 * a).toInt()
        c.drawRect(0f, 0f, w, h, pGrid)
        pVignette.alpha = (255 * a).toInt()
        c.drawRect(0f, 0f, w, h, pVignette)
        pScan.alpha = (255 * a).toInt()
        c.drawRect(0f, 0f, w, h, pScan)

        // feixe de varredura: rápido na abertura, depois passa devagar de vez em quando
        val beamY = if (animDir == 1) prog * h * 1.2f else ((t % 7f) / 7f) * h * 1.6f - h * 0.3f
        c.save()
        c.translate(0f, beamY - 35 * dp)
        c.drawRect(0f, 0f, w, 70 * dp, pBeam)
        c.restore()
    }

    private fun drawRipple(c: Canvas) {
        val p = (prog / 0.55f).coerceIn(0f, 1f)
        if (p >= 1f) return
        for (k in 0..1) {
            val pk = (p - k * 0.18f).coerceIn(0f, 1f)
            if (pk <= 0f) continue
            val r = cubicOut(pk) * maxDim * 0.9f + 8 * dp
            c.save()
            c.translate(originX, originY)
            c.rotate(pk * 90f)
            c.scale(r, r)
            pStroke.color = pal.a(if (k == 0) pal.primary else pal.secondary, (220 * (1f - pk)).toInt())
            pStroke.strokeWidth = (2.2f * dp) / r
            c.drawPath(unitHex, pStroke)
            c.restore()
        }
    }

    private fun hexProg(o: Int): Float {
        val d = when {
            o == 0 -> 0f
            o <= 6 -> 0.08f + (o - 1) * 0.03f
            else -> 0.22f + (o - 7) * 0.022f
        }
        return ((prog - d) / 0.42f).coerceIn(0f, 1f)
    }

    private fun drawHex(c: Canvas, o: Int, t: Float) {
        val p = hexProg(o)
        if (p <= 0f) return
        val e = backOut(p)
        val ec = cubicOut(p)
        val x = originX + (sx[o] - originX) * e
        val y = originY + (sy[o] - originY) * e
        var sc = (0.2f + 0.8f * e).coerceAtLeast(0.05f)
        if (o == pressed) sc *= 0.9f
        var alpha = ec
        if (p < 0.75f && (frame + o * 3) % 4 == 0) alpha *= 0.3f   // flicker de "glitch" na entrada

        c.save()
        c.translate(x, y)
        c.rotate((1f - ec) * -120f)
        c.scale(sc, sc)

        val slot = if (o == 0) null else slots[o - 1]
        val aI = (255 * alpha).toInt()

        if (slot != null && slot.isEmpty && !editMode) {
            pStroke.color = pal.a(pal.primary, (aI * 0.2f).toInt())
            pStroke.strokeWidth = 1f * dp
            c.drawPath(hexPath, pStroke)
            c.restore()
            return
        }

        val act = slot?.action
        val on = act != null && data?.state?.get(act.ordinal) == true
        val rec = act == Action.RECORDER && RecorderService.isRecording
        val pulse = 0.5f + 0.5f * sin(t * 2.4f - o * 0.55f)
        val blink = if (rec) 0.5f + 0.5f * sin(t * 6f) else 0f
        val base = if (rec) pal.secondary else pal.primary

        val fillA = when {
            o == pressed -> 150
            rec -> (70 + 80 * blink).toInt()
            on -> 92
            slot?.isEmpty == true -> 10
            else -> 30
        }
        pFill.color = pal.a(base, (fillA * alpha).toInt())
        c.drawPath(hexPath, pFill)

        pGlow.color = pal.a(base, ((30 + 60 * pulse) * alpha).toInt())
        pGlow.strokeWidth = 5f * dp
        c.drawPath(hexPath, pGlow)

        pStroke.color = pal.a(base, if (slot?.isEmpty == true) aI / 3 else aI)
        pStroke.strokeWidth = 1.4f * dp
        c.drawPath(hexPath, pStroke)
        pStroke.color = pal.a(base, (aI * 0.35f).toInt())
        pStroke.strokeWidth = 0.8f * dp
        c.drawPath(hexInner, pStroke)

        // barrinha de destaque na aresta de cima
        val edgeY = -rr * 0.866f + 2.2f * dp
        pIcon.color = pal.a(pal.secondary, aI)
        pIcon.strokeWidth = 2.4f * dp
        c.drawLine(-rr * 0.2f, edgeY, rr * 0.2f, edgeY, pIcon)

        if (o == 0) {
            drawCore(c, t, aI)
        } else if (slot != null) {
            val i = o - 1
            val textColor = if (on || rec || o == pressed) Color.WHITE else pal.text
            when (slot.type) {
                'A' -> {
                    pIcon.color = pal.a(if (on || rec) Color.WHITE else pal.primary, aI)
                    HexIcons.draw(c, act, 0f, -rr * 0.12f, rr * 0.5f, pIcon, on)
                    drawLabel(c, if (rec) recLabel else labels[i], textColor, aI)
                    if (on && !rec) drawOnTag(c, aI)
                }
                'P' -> {
                    val bmp = icons[i]
                    val s = rr * 0.6f
                    if (bmp != null) {
                        iconRect.set(-s / 2, -rr * 0.12f - s / 2, s / 2, -rr * 0.12f + s / 2)
                        pBmp.alpha = aI
                        c.drawBitmap(bmp, null, iconRect, pBmp)
                    }
                    drawLabel(c, labels[i], textColor, aI)
                }
                'I' -> drawInfo(c, slot.info, i, aI)
                else -> {
                    pIcon.color = pal.a(pal.primary, aI / 2)
                    HexIcons.draw(c, null, 0f, -rr * 0.1f, rr * 0.5f, pIcon)
                    drawLabel(c, labels[i], pal.a(pal.text, 120), aI)
                }
            }
        }
        c.restore()
    }

    private fun drawLabel(c: Canvas, s: String, color: Int, a: Int) {
        pLabel.textSize = 8.6f * spx * (hr / (40 * dp)).coerceIn(0.8f, 1.15f)
        pLabel.color = color
        pLabel.alpha = min(Color.alpha(color), a)
        c.drawText(s, 0f, rr * 0.55f, pLabel)
    }

    private fun drawOnTag(c: Canvas, a: Int) {
        pFill.color = pal.a(pal.secondary, a)
        val w = rr * 0.34f; val h = 9 * dp
        tmpRect.set(rr * 0.28f, -rr * 0.62f, rr * 0.28f + w, -rr * 0.62f + h)
        c.drawRect(tmpRect, pFill)
        pLabel.textSize = 7 * spx
        pLabel.color = Color.BLACK
        pLabel.alpha = a
        c.drawText("ON", tmpRect.centerX(), tmpRect.bottom - 2 * dp, pLabel)
    }

    private fun drawInfo(c: Canvas, info: Info?, i: Int, a: Int) {
        val d = data
        val pct = when (info) {
            Info.RAM -> d?.ramPct ?: 0
            Info.STORAGE -> d?.storagePct ?: 0
            Info.BATTERY -> d?.batteryPct ?: 0
            null -> 0
        }
        val r = rr * 0.42f
        val cy = -rr * 0.1f
        tmpRect.set(-r, cy - r, r, cy + r)
        pIcon.strokeWidth = 3.2f * dp
        pIcon.color = pal.a(pal.primary, a / 5)
        c.drawArc(tmpRect, 135f, 270f, false, pIcon)
        pIcon.color = pal.a(if (pct > 85) pal.secondary else pal.primary, a)
        c.drawArc(tmpRect, 135f, 270f * pct / 100f, false, pIcon)
        pNum.textSize = 11.5f * spx
        pNum.color = pal.a(Color.WHITE, a)
        c.drawText("$pct%", 0f, cy + 4 * dp, pNum)
        drawLabel(c, labels[i], pal.text, a)
    }

    private fun drawCore(c: Canvas, t: Float, a: Int) {
        // arcos girando em sentidos opostos — o "reator"
        val r1 = rr * 0.64f
        tmpRect.set(-r1, -r1, r1, r1)
        pIcon.strokeWidth = 2f * dp
        pIcon.color = pal.a(pal.primary, a)
        c.save()
        c.rotate(t * 50f)
        for (k in 0 until 3) c.drawArc(tmpRect, k * 120f, 70f, false, pIcon)
        c.restore()
        pDash.color = pal.a(pal.secondary, (a * 0.8f).toInt())
        pDash.strokeWidth = 1.3f * dp
        c.save()
        c.rotate(-t * 80f)
        c.drawCircle(0f, 0f, rr * 0.5f, pDash)
        c.restore()

        if (editMode) {
            pNum.textSize = 13 * spx
            pNum.color = pal.a(Color.WHITE, a)
            c.drawText("HEX", 0f, 5 * dp, pNum)
            return
        }
        val bat = data?.batteryPct ?: 0
        pNum.textSize = 14 * spx
        pNum.color = pal.a(Color.WHITE, a)
        c.drawText("$bat%", 0f, 3 * dp, pNum)
        pLabel.textSize = 7 * spx
        pLabel.color = pal.a(if (data?.charging == true) pal.secondary else pal.text, a)
        c.drawText(if (data?.charging == true) "CARREGANDO" else "ENERGIA", 0f, 14 * dp, pLabel)
    }

    private fun drawPanel(c: Canvas, t: Float) {
        val p = ((prog - 0.05f) / 0.5f).coerceIn(0f, 1f)
        if (p <= 0f) return
        val e = cubicOut(p)
        val a = (255 * e).toInt()
        c.save()
        val half = panel.width() / 2f * e
        c.clipRect(panel.centerX() - half - 4 * dp, panel.top - 4 * dp, panel.centerX() + half + 4 * dp, panel.bottom + 4 * dp)
        c.translate(0f, (1f - e) * -20 * dp)

        pFill.color = pal.a(pal.primary, (26 * e).toInt())
        c.drawPath(panelPath, pFill)
        pGlow.color = pal.a(pal.primary, (50 * e).toInt())
        pGlow.strokeWidth = 5 * dp
        c.drawPath(panelPath, pGlow)
        pStroke.color = pal.a(pal.primary, a)
        pStroke.strokeWidth = 1.4f * dp
        c.drawPath(panelPath, pStroke)

        val l = panel.left + 14 * dp
        val top = panel.top

        pMono.textSize = 9 * spx
        pMono.color = pal.a(pal.text, (a * 0.8f).toInt())
        pMono.textAlign = Paint.Align.LEFT
        c.drawText("現在時刻 // SYS.CLOCK", l, top + 18 * dp, pMono)

        pClock.textSize = 40 * spx
        pClock.color = pal.a(pal.primary, a)
        pClock.textAlign = Paint.Align.LEFT
        c.drawText(hhmm, l, top + 64 * dp, pClock)
        val cw = pClock.measureText(hhmm)
        pClock.textSize = 20 * spx
        pClock.color = pal.a(pal.secondary, a)
        c.drawText(":$secs", l + cw + 2 * dp, top + 64 * dp, pClock)

        pMono.textSize = 10.5f * spx
        pMono.color = pal.a(pal.text, a)
        val cursor = if ((t * 2f).toInt() % 2 == 0) "_" else " "
        c.drawText(dateStr + cursor, l, top + 86 * dp, pMono)

        // barras segmentadas à direita
        val d = data
        val barsX = panel.right - 132 * dp
        drawBar(c, "BAT", d?.batteryPct ?: 0, barsX, top + 30 * dp, a)
        drawBar(c, "RAM", d?.ramPct ?: 0, barsX, top + 52 * dp, a)
        drawBar(c, "ARM", d?.storagePct ?: 0, barsX, top + 74 * dp, a)

        // trilho de varredura na base do painel
        val sy = panel.bottom - 8 * dp
        pStroke.color = pal.a(pal.primary, (a * 0.3f).toInt())
        pStroke.strokeWidth = 1 * dp
        c.drawLine(l, sy, panel.right - 24 * dp, sy, pStroke)
        val sxp = l + ((t * 0.35f) % 1f) * (panel.right - 24 * dp - l - 30 * dp)
        pStroke.color = pal.a(pal.secondary, a)
        pStroke.strokeWidth = 2.5f * dp
        c.drawLine(sxp, sy, sxp + 30 * dp, sy, pStroke)
        c.restore()
    }

    private fun drawBar(c: Canvas, label: String, pct: Int, x: Float, y: Float, a: Int) {
        pMono.textSize = 9.5f * spx
        pMono.textAlign = Paint.Align.LEFT
        pMono.color = pal.a(pal.text, a)
        c.drawText(label, x, y + 8 * dp, pMono)
        val segs = 10
        val sw = 6.5f * dp; val sh = 9 * dp; val gap = 2 * dp
        val bx = x + 26 * dp
        val lit = (pct * segs + 50) / 100
        for (k in 0 until segs) {
            val col = if (k < lit) (if (pct > 85 && label != "BAT") pal.secondary else pal.primary) else pal.a(pal.primary, 40)
            pFill.color = if (k < lit) pal.a(col, a) else pal.a(col, a / 6)
            val sx0 = bx + k * (sw + gap)
            c.drawRect(sx0, y, sx0 + sw, y + sh, pFill)
        }
        pMono.textAlign = Paint.Align.RIGHT
        c.drawText("$pct%", x + 130 * dp - 8 * dp, y + 8 * dp, pMono)
        pMono.textAlign = Paint.Align.LEFT
    }

    private fun drawFooter(c: Canvas, t: Float) {
        val p = ((prog - 0.55f) / 0.4f).coerceIn(0f, 1f)
        if (p <= 0f) return
        val a = (255 * p).toInt()
        val margin = 16 * dp
        val baseY = height - 50 * dp

        // ---- assinatura: Mitz 7k ----
        val n = (p * sig.length + 0.999f).toInt().coerceIn(0, sig.length)
        val x = width - margin - sigW
        val glitch = p < 1f || (t % 3.3f) < 0.14f
        if (glitch) {
            val off = (2 + (frame % 3)) * dp
            pSigGhost.color = Color.argb((a * 0.55f).toInt(), 0, 240, 255)
            c.drawText(sig, 0, n, x - off, baseY, pSigGhost)
            pSigGhost.color = Color.argb((a * 0.55f).toInt(), 255, 0, 160)
            c.drawText(sig, 0, n, x + off, baseY + dp, pSigGhost)
        }
        c.save()
        c.translate(x, 0f)
        pSig.alpha = a
        c.drawText(sig, 0, n, 0f, baseY, pSig)
        c.restore()
        pMono.textSize = 8 * spx
        pMono.textAlign = Paint.Align.RIGHT
        pMono.color = pal.a(pal.text, (a * 0.6f).toInt())
        c.drawText("// SIGNED", width - margin, baseY - pSig.textSize - 2 * dp, pMono)
        pFill.color = pal.a(pal.secondary, a)
        c.drawRect(width - margin - sigW * p, baseY + 7 * dp, width - margin, baseY + 9 * dp, pFill)

        // ---- telemetria no canto esquerdo ----
        val now = SystemClock.uptimeMillis()
        if (now - lastNoise > 140) {
            lastNoise = now
            hexNoise = "0x" + Integer.toHexString((now * 2654435761L).toInt() or 0x10000000).uppercase()
        }
        pMono.textAlign = Paint.Align.LEFT
        pMono.textSize = 9 * spx
        pMono.color = pal.a(pal.text, (a * 0.7f).toInt())
        c.drawText("HEX.CORE v1.0", margin, baseY - 24 * dp, pMono)
        c.drawText(linkLine, margin, baseY - 11 * dp, pMono)
        pMono.color = pal.a(pal.primary, a)
        c.drawText(hexNoise, margin, baseY + 2 * dp, pMono)
    }

    private fun updateClock() {
        val ms = System.currentTimeMillis()
        val sec = ms / 1000
        if (sec == lastSec) return
        lastSec = sec
        cal.timeInMillis = ms
        hhmm = two(cal.get(Calendar.HOUR_OF_DAY)) + ":" + two(cal.get(Calendar.MINUTE))
        secs = two(cal.get(Calendar.SECOND))
        if (!editMode) dateStr = dateFmt.format(cal.time).replace(".", "").uppercase()
        data?.refresh()
        if (!editMode) linkLine = "LINK ▸ ESTÁVEL  RAM " + String.format(Locale.US, "%.1f/%.1fG", data?.ramUsedGb ?: 0f, data?.ramTotalGb ?: 0f)
        if (RecorderService.isRecording) {
            val el = ((SystemClock.elapsedRealtime() - RecorderService.startedAt) / 1000).toInt()
            recLabel = "REC " + two(el / 60) + ":" + two(el % 60)
        }
    }

    private fun two(v: Int) = if (v < 10) "0$v" else v.toString()

    // =====================================================================
    // Toque
    // =====================================================================

    private fun hit(x: Float, y: Float): Int {
        val lim = hr * 0.86f
        val lim2 = lim * lim
        for (o in 0..18) {
            val dx = x - sx[o]; val dy = y - sy[o]
            if (dx * dx + dy * dy < lim2) return o
        }
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editMode && animDir != 0) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = hit(e.x, e.y)
                downOutside = pressed == -1
                longFired = false
                if (pressed >= 0) {
                    postDelayed(longPress, 480)
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressed >= 0 && hit(e.x, e.y) != pressed) {
                    pressed = -1
                    removeCallbacks(longPress)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val h = pressed
                pressed = -1
                if (!longFired) {
                    when {
                        h == 0 -> listener?.onCenterTap()
                        h > 0 -> listener?.onSlotTap(h - 1, slots[h - 1])
                        downOutside && hit(e.x, e.y) == -1 -> listener?.onDismissRequest()
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                pressed = -1
                invalidate()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(tick)
        removeCallbacks(longPress)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        invalidate()
    }

    // =====================================================================
    // Ícones de apps (carregados fora da thread de UI)
    // =====================================================================

    private fun loadAppIcons() {
        val gen = ++loadGen
        val snapshot = slots.copyOf()
        val pm = context.packageManager
        val px = (44 * dp).toInt()
        Thread {
            val bmps = arrayOfNulls<Bitmap>(snapshot.size)
            val names = arrayOfNulls<String>(snapshot.size)
            for (i in snapshot.indices) {
                val s = snapshot[i]
                if (s.type != 'P') continue
                try {
                    val d = pm.getApplicationIcon(s.value)
                    val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                    val cv = Canvas(b)
                    d.setBounds(0, 0, px, px)
                    d.draw(cv)
                    bmps[i] = b
                    val label = pm.getApplicationLabel(pm.getApplicationInfo(s.value, 0)).toString()
                    names[i] = label.uppercase().let { if (it.length > 9) it.substring(0, 8) + "." else it }
                } catch (_: Exception) {
                    names[i] = "SUMIU?"
                }
            }
            post {
                if (gen != loadGen) return@post
                for (i in snapshot.indices) {
                    if (snapshot[i].type == 'P') {
                        icons[i] = bmps[i]
                        labels[i] = names[i] ?: "APP"
                    } else icons[i] = null
                }
                invalidate()
            }
        }.start()
    }

    companion object {
        private const val OPEN_MS = 720f
        private const val CLOSE_MS = 300f
        private fun cubicOut(p: Float): Float { val q = 1f - p; return 1f - q * q * q }
        private fun backOut(p: Float): Float {
            val c1 = 1.70158f; val c3 = c1 + 1f; val q = p - 1f
            return 1f + c3 * q * q * q + c1 * q * q
        }
    }
}
