package com.xgeorge.cheki

import android.animation.AnimatorInflater
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import com.xgeorge.cheki.Ui.dp

/**
 * Главная кнопка. Она же показывает работу: синяя полоса — забираю из ФНС, зелёная — отправляю на сайт,
 * потом галочка. Жёлтая — что-то не вышло, можно повторить.
 */
class GoButton(c: Context) : View(c) {
    enum class Look(val back: Int, val ink: Int) {
        IDLE(Ui.CORAL, Ui.WHITE), FETCH(0xFFE4EEF4.toInt(), Ui.INK), SEND(0xFFE3F0E8.toInt(), Ui.INK), DONE(Ui.GREEN, Ui.WHITE), WARN(0xFFFFE9B8.toInt(), Ui.NOTE_INK)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.face(c, 600); textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 19f, resources.displayMetrics) }
    private val round = Path()
    private var look = Look.IDLE
    private var label = ""
    private var back = look.back
    private var part = 0f
    private var goal = 0f
    private var tick = 1f
    private var turning: ValueAnimator? = null
    private var filling: ValueAnimator? = null
    val busy get() = look == Look.FETCH || look == Look.SEND

    init {
        isFocusable = true
        stateListAnimator = AnimatorInflater.loadStateListAnimator(c, R.animator.press)
    }

    fun show(l: Look, text: String, p: Float = 0f) {
        contentDescription = text
        val same = l == look
        if (!same) {
            val from = back
            if (l == Look.FETCH || l == Look.SEND) { filling?.cancel(); part = 0f; goal = 0f }
            look = l
            tick = if (l == Look.DONE) 0f else 1f
            turning?.cancel()
            turning = ValueAnimator.ofFloat(0f, 1f).setDuration(if (l == Look.DONE) 520L else 260L).apply {
                addUpdateListener {
                    back = ArgbEvaluator().evaluate(minOf(1f, it.animatedFraction * 2), from, l.back) as Int
                    if (l == Look.DONE) tick = it.animatedFraction
                    invalidate()
                }
                start()
            }
        }
        // Назад полоса не ходит: месяцы разной длины, а работа всегда продвигается.
        if (p > goal) {
            goal = p.coerceAtMost(1f)
            filling?.cancel()
            filling = ValueAnimator.ofFloat(part, goal).setDuration(380).apply {
                interpolator = DecelerateInterpolator(2f)
                addUpdateListener { part = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        if (label != text || !same) { label = text; invalidate() }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(66))
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val r = context.dp(20).toFloat()
        round.reset(); round.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, Path.Direction.CW)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.save(); c.clipPath(round)
        paint.color = back
        paint.shader = if (look == Look.IDLE && back == Ui.CORAL) LinearGradient(0f, 0f, 0f, h * .6f, 0xFFC95444.toInt(), Ui.CORAL, Shader.TileMode.CLAMP) else null
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        if (busy) {
            val x = w * (0.04f + 0.96f * part)
            inscription(c, look.ink)
            c.save(); c.clipRect(0f, 0f, x, h)
            paint.color = if (look == Look.SEND) Ui.GREEN else Ui.BLUE
            c.drawRect(0f, 0f, w, h, paint)
            inscription(c, Ui.WHITE)
            c.restore()
        } else inscription(c, look.ink)
        c.restore()
        if (look == Look.WARN) {
            icon.color = Ui.NOTE_LINE; icon.strokeWidth = context.dp(1).toFloat(); icon.pathEffect = null
            c.drawPath(round, icon)
        }
    }

    private fun inscription(c: Canvas, color: Int) {
        val u = resources.displayMetrics.density
        val pic = if (busy) 0f else 34 * u
        val s = TextUtils.ellipsize(label, words, width - pic - 32 * u, TextUtils.TruncateAt.END).toString()
        val x = (width - words.measureText(s) - pic) / 2
        words.color = color
        c.drawText(s, x + pic, height / 2f - (words.ascent() + words.descent()) / 2, words)
        if (busy) return
        c.save(); c.translate(x, height / 2f - 12 * u); c.scale(u, u)
        icon.color = color; icon.strokeWidth = 2.2f
        val p = Path()
        when (look) {
            Look.DONE -> { p.moveTo(5f, 12.5f); p.lineTo(9.5f, 17f); p.lineTo(19f, 7f); PathMeasure(p, false).let { m -> Path().also { m.getSegment(0f, m.length * tick, it, true) } }.let { c.drawPath(it, icon) } }
            Look.WARN -> { p.addArc(5f, 5f, 19f, 19f, 0f, -300f); p.moveTo(17f, 3f); p.lineTo(17f, 7f); p.lineTo(13f, 7f); c.drawPath(p, icon) }
            else -> { p.moveTo(12f, 4f); p.lineTo(12f, 15f); p.moveTo(7f, 10.5f); p.lineTo(12f, 15.5f); p.lineTo(17f, 10.5f); p.moveTo(5f, 20f); p.lineTo(19f, 20f); c.drawPath(p, icon) }
        }
        c.restore()
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
    override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(i); i.isEnabled = !busy }
}
