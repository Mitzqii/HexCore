package com.mitz.hexcore

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/**
 * Ícones vetoriais desenhados direto no Canvas (zero bitmaps, zero alocação por frame).
 * Coordenadas normalizadas em [-0.5, 0.5] e multiplicadas por [s].
 */
object HexIcons {
    private val p = Path()
    private val r = RectF()

    fun draw(c: Canvas, a: Action?, cx: Float, cy: Float, s: Float, paint: Paint, on: Boolean = false) {
        c.save()
        c.translate(cx, cy)
        paint.strokeWidth = s * 0.075f
        when (a) {
            Action.SCREENSHOT -> screenshot(c, s, paint)
            Action.WIFI -> wifi(c, s, paint)
            Action.BLUETOOTH -> bluetooth(c, s, paint)
            Action.AIRPLANE -> plane(c, s, paint)
            Action.HOTSPOT -> hotspot(c, s, paint)
            Action.FLASHLIGHT -> torch(c, s, paint, on)
            Action.PHOTO -> camera(c, s, paint)
            Action.RECORDER -> mic(c, s, paint)
            Action.LOCK -> lock(c, s, paint)
            Action.NOTIFS -> bell(c, s, paint)
            Action.RECENTS -> recents(c, s, paint)
            Action.SETTINGS -> nut(c, s, paint)
            null -> plus(c, s, paint)
        }
        c.restore()
    }

    private fun line(c: Canvas, s: Float, x1: Float, y1: Float, x2: Float, y2: Float, pt: Paint) =
        c.drawLine(x1 * s, y1 * s, x2 * s, y2 * s, pt)

    private fun screenshot(c: Canvas, s: Float, pt: Paint) {
        val e = 0.45f; val k = 0.18f
        p.reset()
        p.moveTo(-e * s, (-e + k) * s); p.lineTo(-e * s, -e * s); p.lineTo((-e + k) * s, -e * s)
        p.moveTo((e - k) * s, -e * s); p.lineTo(e * s, -e * s); p.lineTo(e * s, (-e + k) * s)
        p.moveTo(e * s, (e - k) * s); p.lineTo(e * s, e * s); p.lineTo((e - k) * s, e * s)
        p.moveTo((-e + k) * s, e * s); p.lineTo(-e * s, e * s); p.lineTo(-e * s, (e - k) * s)
        c.drawPath(p, pt)
        c.drawCircle(0f, 0f, s * 0.12f, pt)
    }

    private fun wifi(c: Canvas, s: Float, pt: Paint) {
        val cy = 0.32f * s
        for (i in 1..3) {
            val rr = s * (0.2f * i)
            r.set(-rr, cy - rr, rr, cy + rr)
            c.drawArc(r, 225f, 90f, false, pt)
        }
        val st = pt.style
        pt.style = Paint.Style.FILL
        c.drawCircle(0f, cy, s * 0.06f, pt)
        pt.style = st
    }

    private fun bluetooth(c: Canvas, s: Float, pt: Paint) {
        p.reset()
        p.moveTo(-0.25f * s, -0.22f * s)
        p.lineTo(0.22f * s, 0.22f * s)
        p.lineTo(0f, 0.46f * s)
        p.lineTo(0f, -0.46f * s)
        p.lineTo(0.22f * s, -0.22f * s)
        p.lineTo(-0.25f * s, 0.22f * s)
        c.drawPath(p, pt)
    }

    private fun plane(c: Canvas, s: Float, pt: Paint) {
        line(c, s, 0f, -0.48f, 0f, 0.38f, pt)
        p.reset()
        p.moveTo(-0.46f * s, 0.08f * s); p.lineTo(0f, -0.14f * s); p.lineTo(0.46f * s, 0.08f * s)
        p.moveTo(-0.18f * s, 0.46f * s); p.lineTo(0f, 0.34f * s); p.lineTo(0.18f * s, 0.46f * s)
        c.drawPath(p, pt)
    }

    private fun hotspot(c: Canvas, s: Float, pt: Paint) {
        val st = pt.style
        pt.style = Paint.Style.FILL
        c.drawCircle(0f, 0f, s * 0.08f, pt)
        pt.style = st
        for (i in 1..2) {
            val rr = s * (0.2f * i + 0.04f)
            r.set(-rr, -rr, rr, rr)
            c.drawArc(r, 140f, 80f, false, pt)
            c.drawArc(r, -40f, 80f, false, pt)
        }
        line(c, s, 0f, 0.1f, 0f, 0.48f, pt)
    }

    private fun torch(c: Canvas, s: Float, pt: Paint, on: Boolean) {
        p.reset()
        p.moveTo(-0.28f * s, -0.22f * s); p.lineTo(0.28f * s, -0.22f * s)
        p.lineTo(0.15f * s, 0.05f * s); p.lineTo(-0.15f * s, 0.05f * s); p.close()
        p.addRect(-0.15f * s, 0.05f * s, 0.15f * s, 0.48f * s, Path.Direction.CW)
        c.drawPath(p, pt)
        line(c, s, 0f, 0.16f, 0f, 0.28f, pt)
        if (on) {
            line(c, s, 0f, -0.32f, 0f, -0.5f, pt)
            line(c, s, -0.22f, -0.3f, -0.34f, -0.44f, pt)
            line(c, s, 0.22f, -0.3f, 0.34f, -0.44f, pt)
        }
    }

    private fun camera(c: Canvas, s: Float, pt: Paint) {
        r.set(-0.48f * s, -0.26f * s, 0.48f * s, 0.38f * s)
        c.drawRoundRect(r, s * 0.06f, s * 0.06f, pt)
        p.reset()
        p.moveTo(-0.16f * s, -0.26f * s); p.lineTo(-0.1f * s, -0.4f * s)
        p.lineTo(0.1f * s, -0.4f * s); p.lineTo(0.16f * s, -0.26f * s)
        c.drawPath(p, pt)
        c.drawCircle(0f, 0.06f * s, 0.17f * s, pt)
        c.drawCircle(0.34f * s, -0.14f * s, 0.02f * s, pt)
    }

    private fun mic(c: Canvas, s: Float, pt: Paint) {
        r.set(-0.14f * s, -0.48f * s, 0.14f * s, 0.1f * s)
        c.drawRoundRect(r, 0.14f * s, 0.14f * s, pt)
        r.set(-0.28f * s, -0.18f * s, 0.28f * s, 0.3f * s)
        c.drawArc(r, 0f, 180f, false, pt)
        line(c, s, 0f, 0.3f, 0f, 0.46f, pt)
        line(c, s, -0.16f, 0.46f, 0.16f, 0.46f, pt)
    }

    private fun lock(c: Canvas, s: Float, pt: Paint) {
        r.set(-0.32f * s, -0.04f * s, 0.32f * s, 0.46f * s)
        c.drawRect(r, pt)
        r.set(-0.2f * s, -0.46f * s, 0.2f * s, -0.06f * s)
        c.drawArc(r, 180f, 180f, false, pt)
        line(c, s, -0.2f, -0.26f, -0.2f, -0.04f, pt)
        line(c, s, 0.2f, -0.26f, 0.2f, -0.04f, pt)
        line(c, s, 0f, 0.14f, 0f, 0.28f, pt)
    }

    private fun bell(c: Canvas, s: Float, pt: Paint) {
        p.reset()
        p.moveTo(-0.38f * s, 0.26f * s); p.lineTo(0.38f * s, 0.26f * s)
        p.moveTo(-0.27f * s, 0.26f * s); p.lineTo(-0.27f * s, -0.06f * s)
        p.quadTo(-0.27f * s, -0.42f * s, 0f, -0.42f * s)
        p.quadTo(0.27f * s, -0.42f * s, 0.27f * s, -0.06f * s)
        p.lineTo(0.27f * s, 0.26f * s)
        c.drawPath(p, pt)
        c.drawCircle(0f, 0.4f * s, 0.06f * s, pt)
    }

    private fun recents(c: Canvas, s: Float, pt: Paint) {
        r.set(-0.3f * s, -0.24f * s, 0.42f * s, 0.42f * s)
        c.drawRect(r, pt)
        p.reset()
        p.moveTo(-0.42f * s, 0.26f * s); p.lineTo(-0.42f * s, -0.42f * s); p.lineTo(0.26f * s, -0.42f * s)
        c.drawPath(p, pt)
    }

    private fun nut(c: Canvas, s: Float, pt: Paint) {
        p.reset()
        for (i in 0..5) {
            val ang = Math.toRadians((60.0 * i) + 30.0)
            val x = (cos(ang) * 0.46 * s).toFloat()
            val y = (sin(ang) * 0.46 * s).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        c.drawPath(p, pt)
        c.drawCircle(0f, 0f, 0.17f * s, pt)
    }

    private fun plus(c: Canvas, s: Float, pt: Paint) {
        line(c, s, -0.22f, 0f, 0.22f, 0f, pt)
        line(c, s, 0f, -0.22f, 0f, 0.22f, pt)
    }
}
