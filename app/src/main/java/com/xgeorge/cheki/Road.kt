package com.xgeorge.cheki

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.SystemClock
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Дорога чека: ФНС → телефон → сайт. Пока идёт работа, по ней летят чеки. Рисунок из утверждённого макета, поле 326×116. */
class Road(c: Context) : View(c) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val word = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 13f; typeface = Ui.face(c, 500) }
    private val ways = listOf(arc(74f, 96f, 116f, 134f), arc(192f, 210f, 230f, 250f))
    private val measures = ways.map { PathMeasure(it, false) }
    private class Flight(val way: Int, val start: Long)
    private val flights = mutableListOf<Flight>()
    private val hits = LongArray(3)
    private val calm get() = !ValueAnimator.areAnimatorsEnabled()

    var stage = Stage.IDLE
        set(v) {
            if (field == v) return
            field = v
            contentDescription = when (v) {
                Stage.IDLE -> "Чеки идут из ФНС в телефон, а из телефона на сайт"
                Stage.SEND -> "Чеки идут из телефона на сайт"
                else -> "Чеки идут из ФНС в телефон"
            }
            invalidate()
        }

    init { contentDescription = "Чеки идут из ФНС в телефон, а из телефона на сайт" }

    /** Один чек полетел. Много сразу не рисуем: важно видеть, что дело движется. */
    fun fly(way: Int) {
        val now = SystemClock.uptimeMillis()
        if (calm || !isShown) return
        val last = flights.lastOrNull { it.way == way }?.start ?: 0
        val start = max(now, last + 170)
        if (start - now > 900) return
        flights += Flight(way, start)
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = MeasureSpec.getSize(w).let { setMeasuredDimension(it, it * 116 / 326) }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val k = width / 326f
        c.scale(k, k)
        way(c, 0, stage == Stage.ASK || stage == Stage.FETCH, Ui.BLUE, now)
        way(c, 1, stage == Stage.SEND, Ui.GREEN, now)
        node(c, 0, 42f, now) { office(c) }
        node(c, 1, 163f, now) { phone(c, now) }
        node(c, 2, 285f, now) { screen(c) }
        label(c, "ФНС", 42f, stage == Stage.ASK || stage == Stage.FETCH)
        label(c, "Телефон", 163f, stage != Stage.IDLE)
        label(c, "Сайт", 285f, stage == Stage.SEND)
        flights.removeAll { f ->
            val t = (now - f.start) / FLIGHT
            if (t >= 1f) hits[f.way + 1] = now else if (t >= 0f) receipt(c, f.way, t)
            t >= 1f
        }
        val moving = stage != Stage.IDLE || flights.isNotEmpty() || hits.any { now - it < HIT }
        if (moving && !calm && isShown) postInvalidateOnAnimation()
    }

    private fun way(c: Canvas, i: Int, on: Boolean, color: Int, now: Long) {
        line.color = if (on) color else 0x4726304E
        line.strokeWidth = 1.6f
        line.pathEffect = DashPathEffect(floatArrayOf(5f, 6f), if (on && !calm) -(now % 700) / 700f * 11 else 0f)
        c.drawPath(ways[i], line)
        line.pathEffect = null
    }

    /** Предмет слегка подпрыгивает, когда чек долетел. */
    private fun node(c: Canvas, i: Int, x: Float, now: Long, draw: () -> Unit) {
        val t = (now - hits[i]) / HIT.toFloat()
        val s = if (t in 0f..1f) 1 + 0.09f * kotlin.math.sin(t * Math.PI).toFloat() else 1f
        c.save(); c.scale(s, s, x, 82f); draw(); c.restore()
    }

    private fun label(c: Canvas, s: String, x: Float, on: Boolean) { word.color = if (on) Ui.INK else Ui.FAINT; c.drawText(s, x, 108f, word) }

    private fun shape(c: Canvas, p: Path, color: Int, tint: Int, w: Float = 1.8f) {
        if (tint != 0) { fill.color = tint; c.drawPath(p, fill) }
        line.color = color; line.strokeWidth = w
        c.drawPath(p, line)
    }

    private fun office(c: Canvas) {
        shape(c, Path().apply { moveTo(14f, 40f); lineTo(42f, 22f); lineTo(70f, 40f); close() }, Ui.BLUE, 0x120E71A7)
        shape(c, Path().apply { moveTo(17f, 82f); lineTo(67f, 82f); moveTo(20f, 76f); lineTo(64f, 76f); for (x in listOf(22f, 32f, 52f, 62f)) { moveTo(x, 44f); lineTo(x, 72f) } }, Ui.BLUE, 0)
        shape(c, Path().apply { addRect(37.5f, 48f, 46.5f, 72f, Path.Direction.CW) }, Ui.CORAL, 0x21BE3F2F)
    }

    private fun phone(c: Canvas, now: Long) {
        shape(c, Path().apply { addRoundRect(143f, 14f, 183f, 86f, 8f, 8f, Path.Direction.CW) }, Ui.BLUE, 0x120E71A7)
        shape(c, Path().apply { moveTo(157f, 20.5f); lineTo(169f, 20.5f); moveTo(151f, 36f); lineTo(175f, 36f); moveTo(151f, 45f); lineTo(175f, 45f); moveTo(151f, 54f); lineTo(168f, 54f) }, 0x990E71A7.toInt(), 0, 1.2f)
        shape(c, Path().apply { addRoundRect(151f, 65f, 175f, 75f, 4f, 4f, Path.Direction.CW) }, Ui.CORAL, 0x21BE3F2F)
        if (stage == Stage.ASK || stage == Stage.FETCH) {
            val t = if (calm) 0.5f else (now % 2600) / 1300f
            val y = 30 + 30 * (if (t > 1) 2 - t else t)
            line.color = Ui.CORAL; line.strokeWidth = 2f
            c.drawLine(149f, y, 177f, y, line)
        }
    }

    private fun screen(c: Canvas) {
        shape(c, Path().apply { addRoundRect(256f, 22f, 314f, 82f, 7f, 7f, Path.Direction.CW) }, Ui.BLUE, 0x120E71A7)
        shape(c, Path().apply { moveTo(256f, 34f); lineTo(314f, 34f); moveTo(262f, 28f); lineTo(264f, 28f); moveTo(268f, 28f); lineTo(270f, 28f) }, 0x990E71A7.toInt(), 0, 1.2f)
        shape(c, Path().apply { moveTo(265f, 74f); lineTo(265f, 60f); moveTo(276f, 74f); lineTo(276f, 50f); moveTo(301f, 74f); lineTo(301f, 56f) }, Ui.BLUE, 0)
        shape(c, Path().apply { addRect(284f, 43f, 292f, 74f, Path.Direction.CW) }, Ui.CORAL, 0x21BE3F2F)
    }

    private fun receipt(c: Canvas, way: Int, t: Float) {
        val e = if (t < .5f) 2 * t * t else 1 - (2 - 2 * t) * (2 - 2 * t) / 2
        val at = FloatArray(2)
        measures[way].getPosTan(measures[way].length * e, at, null)
        c.save()
        c.translate(at[0], at[1]); c.rotate((e - .5f) * 24)
        val s = min(1f, min(t * 5, (1 - t) * 5 + .35f)); c.scale(s, s)
        shape(c, Path().apply { moveTo(-7f, -10f); lineTo(7f, -10f); lineTo(7f, 9f); lineTo(3.5f, 6.5f); lineTo(0f, 9f); lineTo(-3.5f, 6.5f); lineTo(-7f, 9f); close() }, Ui.CORAL, Ui.WHITE, 1.6f)
        shape(c, Path().apply { moveTo(-3.5f, -5f); lineTo(3.5f, -5f); moveTo(-3.5f, -1f); lineTo(3.5f, -1f) }, Ui.CORAL, 0, 1.3f)
        c.restore()
    }

    private companion object {
        const val FLIGHT = 620f
        const val HIT = 420L
        fun arc(a: Float, b: Float, c: Float, d: Float) = Path().apply { moveTo(a, 44f); cubicTo(b, 22f, c, 22f, d, 44f) }
    }
}
