package com.xgeorge.cheki

import android.animation.AnimatorInflater
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Цвета и детали с сайта: кремовая миллиметровка, белые карточки, синяя линия, коралловая кнопка. */
object Ui {
    const val GROUND = 0xFFF3F0E8.toInt()
    const val INK = 0xFF141A2A.toInt()
    const val SOFT = 0xFF454C5E.toInt()
    const val FAINT = 0xFF5A6072.toInt()
    const val GREEN = 0xFF18794E.toInt()
    const val BLUE = 0xFF0E71A7.toInt()
    const val CORAL = 0xFFBE3F2F.toInt()
    const val RED = CORAL
    const val WHITE = 0xFFFFFFFF.toInt()
    const val LINE = 0xFFE3E4E7.toInt()
    const val NOTE = 0xFFFFF9EA.toInt()
    const val NOTE_LINE = 0xFFE3C77E.toInt()
    const val NOTE_INK = 0xFF5C4508.toInt()
    const val FRESH = 0xFFEAF5EE.toInt()
    const val FRESH_LINE = 0xFF9CCBB2.toInt()

    private val faces = mutableMapOf<Pair<String, Int>, Typeface>()
    fun face(c: Context, weight: Int, file: String = "onest.ttf"): Typeface = faces.getOrPut(file to weight) {
        Typeface.Builder(c.assets, file).setFontVariationSettings("'wght' $weight").setWeight(weight).build()
            ?: Typeface.create(Typeface.DEFAULT, weight, false)
    }

    /** Крупная надпись тем же шрифтом, что заголовки сайта. */
    fun Context.display(s: CharSequence, size: Float, color: Int = INK) = text(s, size, 500, color).apply {
        typeface = face(context, 500, "unbounded.ttf")
        letterSpacing = -0.035f
    }

    /** Белая карточка с тонкой линией и мягкой тенью. */
    fun Context.tile(fill: Int = WHITE, line: Int = LINE, pad: Int = 16) = column().apply {
        background = card(fill, line)
        elevation = dp(3).toFloat()
        outlineSpotShadowColor = 0x552E281E
        outlineAmbientShadowColor = 0x222E281E
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }
    fun Context.card(fill: Int, line: Int, radius: Int = 24) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), line)
    }

    /** Небольшая белая кнопка, как на сайте. */
    fun Context.chip(s: String) = button(s, 15f, 44, 14, WHITE).apply {
        setTextColor(INK)
        typeface = face(context, 500)
        minWidth = 0; minimumWidth = 0
        setPadding(dp(15), 0, dp(15), 0)
        background = RippleDrawable(ColorStateList.valueOf(0x22141A2A), card(WHITE, LINE, 14), null)
    }

    fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

    fun Context.text(s: CharSequence, size: Float, weight: Int = 400, color: Int = INK): TextView = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = face(context, weight)
        setTextColor(color)
        includeFontPadding = false
        setLineSpacing(0f, 1.12f)
    }

    fun Context.button(s: String, size: Float, height: Int, radius: Int, fill: Int): Button = Button(this).apply {
        text = s
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = face(context, 600)
        setTextColor(WHITE)
        stateListAnimator = AnimatorInflater.loadStateListAnimator(context, R.animator.press)
        minHeight = dp(height)
        minimumHeight = dp(height)
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), box(fill, radius), null)
    }

    /** Текстовая кнопка с зоной нажатия 48dp. */
    fun Context.link(s: String): Button = button(s, 16f, 48, 12, 0).apply {
        setTextColor(BLUE)
        background = RippleDrawable(ColorStateList.valueOf(0x220E71A7), null, box(WHITE, 12))
    }

    fun Context.box(fill: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(2), stroke)
    }

    fun Context.column(gap: Int = 0) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (gap > 0) spaced(gap)
    }

    fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun LinearLayout.spaced(gap: Int) {
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(context.dp(gap), context.dp(gap)) }
    }

    fun wide(height: Int = WRAP_CONTENT, weight: Float = 0f) = LinearLayout.LayoutParams(MATCH_PARENT, height, weight)

    /** Отступы под строку состояния, вырез, панель навигации и клавиатуру. */
    fun fit(root: View, onKeyboard: (Boolean) -> Unit = {}) {
        val l = root.paddingLeft; val t = root.paddingTop; val r = root.paddingRight; val b = root.paddingBottom
        root.setOnApplyWindowInsetsListener { v, i ->
            val p = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(l + p.left, t + p.top, r + p.right, b + p.bottom)
            onKeyboard(i.isVisible(WindowInsets.Type.ime()))
            WindowInsets.CONSUMED
        }
    }

    fun edgeToEdge(a: Activity) {
        a.window.setDecorFitsSystemWindows(false)
        // Иначе под кнопками навигации система рисует белую полосу.
        a.window.isNavigationBarContrastEnforced = false
        val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        a.window.decorView.windowInsetsController?.setSystemBarsAppearance(light, light)
    }

    fun ViewGroup.addAll(vararg v: View): ViewGroup { v.forEach(::addView); return this }
}

/** Белый лист чека: сверху скруглён, снизу ряд отрывных зубцов. */
class PaperDrawable(private val density: Float, tint: Int = Ui.WHITE) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
    private val path = Path()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val r = 20 * density
        val bite = 5 * density
        val step = 14 * density
        path.reset()
        path.addRoundRect(RectF(b), floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
        val holes = Path()
        val n = (b.width() / step).toInt()
        val start = b.left + (b.width() - n * step) / 2 + step / 2
        for (i in 0 until n) holes.addCircle(start + i * step, b.bottom.toFloat(), bite, Path.Direction.CW)
        path.op(holes, Path.Op.DIFFERENCE)
    }

    override fun draw(c: Canvas) = c.drawPath(path, paint)
    override fun setAlpha(a: Int) { paint.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { paint.colorFilter = f }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

class DashView(c: Context) : View(c) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.LINE; strokeWidth = 2 * d; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (2 * d).toInt())
    override fun onDraw(c: Canvas) = c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, paint)
}

/** Клетка миллиметровки на кремовом фоне. */
class GridDrawable(private val density: Float) : Drawable() {
    private val thin = Paint().apply { color = 0x0F345A96; strokeWidth = maxOf(1f, density * 0.6f) }
    private val bold = Paint().apply { color = 0x21345A96; strokeWidth = maxOf(1f, density * 0.6f) }
    override fun draw(c: Canvas) {
        c.drawColor(Ui.GROUND)
        val step = 24 * density
        var i = 0
        while (i * step < bounds.width()) { c.drawLine(i * step, 0f, i * step, bounds.height().toFloat(), if (i % 5 == 0) bold else thin); i++ }
        i = 0
        while (i * step < bounds.height()) { c.drawLine(0f, i * step, bounds.width().toFloat(), i * step, if (i % 5 == 0) bold else thin); i++ }
    }
    override fun setAlpha(a: Int) = Unit
    override fun setColorFilter(f: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

/** Кружок состояния: галочка, восклицательный знак, пустой или крутящаяся дуга. */
class Mark(c: Context) : View(c) {
    enum class Kind { OK, BAD, NONE, BUSY }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    var kind = Kind.NONE
        set(v) { if (field != v) { field = v; invalidate() } }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        c.scale(width / 38f, height / 38f)
        val (fill, line) = when (kind) {
            Kind.OK -> 0x2118794E to Ui.GREEN
            Kind.BAD -> 0xFFFFE9B8.toInt() to 0xFF8A5A00.toInt()
            Kind.BUSY -> 0x210E71A7 to Ui.BLUE
            Kind.NONE -> 0x14141A2A to Ui.FAINT
        }
        p.style = Paint.Style.FILL; p.color = fill
        c.drawCircle(19f, 19f, 19f, p)
        p.style = Paint.Style.STROKE; p.color = line; p.strokeWidth = 2.2f
        when (kind) {
            Kind.OK -> c.drawPath(Path().apply { moveTo(13f, 19.8f); lineTo(17f, 23.8f); lineTo(25.5f, 14.8f) }, p)
            Kind.BAD -> { c.drawLine(19f, 12f, 19f, 20f, p); c.drawPoint(19f, 25.6f, p.apply { strokeWidth = 2.8f }) }
            Kind.NONE -> c.drawLine(14f, 19f, 24f, 19f, p)
            Kind.BUSY -> {
                val turn = if (ValueAnimator.areAnimatorsEnabled()) SystemClock.uptimeMillis() % 1000 * 0.36f else 0f
                c.drawArc(11.5f, 11.5f, 26.5f, 26.5f, turn - 90, 270f, false, p)
                if (isShown && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation()
            }
        }
    }
}
