package com.xgeorge.cheki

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

/** Цвета и детали из утверждённого макета. */
object Ui {
    const val GROUND = 0xFFE6ECE9.toInt()
    const val INK = 0xFF14211B.toInt()
    const val SOFT = 0xFF4C5A53.toInt()
    const val GREEN = 0xFF0B6B4B.toInt()
    const val RED = 0xFFA8201A.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val LINE = 0xFFC3CEC8.toInt()
    const val TRACK = 0xFFD5DFDA.toInt()
    const val NOTE = 0xFFFFE9C2.toInt()
    const val NOTE_INK = 0xFF3D2600.toInt()

    private val faces = mutableMapOf<Int, Typeface>()
    fun face(c: Context, weight: Int): Typeface = faces.getOrPut(weight) {
        Typeface.Builder(c.assets, "golos.ttf").setFontVariationSettings("'wght' $weight").setWeight(weight).build()
            ?: Typeface.create(Typeface.DEFAULT, weight, false)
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
        stateListAnimator = null
        minHeight = dp(height)
        minimumHeight = dp(height)
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), box(fill, radius), null)
    }

    /** Текстовая кнопка с зоной нажатия 48dp. */
    fun Context.link(s: String): Button = button(s, 16f, 48, 12, 0).apply {
        setTextColor(GREEN)
        background = RippleDrawable(ColorStateList.valueOf(0x220B6B4B), null, box(WHITE, 12))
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
class PaperDrawable(private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.WHITE }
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

/** Значок входа: зелёная галочка, красный восклицательный знак или пустой кружок. */
class LoginMark(c: Context, private val login: Login) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    override fun onDraw(c: Canvas) {
        c.scale(width / 22f, height / 22f)
        p.style = if (login == Login.NONE) Paint.Style.STROKE else Paint.Style.FILL
        p.strokeWidth = 2f
        p.color = when (login) { Login.OK -> Ui.GREEN; Login.LOST -> Ui.RED; Login.NONE -> Ui.SOFT }
        c.drawCircle(11f, 11f, if (login == Login.NONE) 9f else 10f, p)
        p.style = Paint.Style.STROKE
        p.color = Ui.WHITE
        if (login == Login.OK) c.drawPath(Path().apply { moveTo(6.5f, 11.3f); lineTo(9.5f, 14.3f); lineTo(15.5f, 8f) }, p)
        if (login == Login.LOST) { c.drawLine(11f, 6f, 11f, 12f, p); p.style = Paint.Style.FILL; c.drawCircle(11f, 15.6f, 1.3f, p) }
    }
}

class BarView(c: Context, private val part: Float) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = Ui.TRACK
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        p.color = Ui.GREEN
        if (part > 0) c.drawRoundRect(0f, 0f, maxOf(width * part, height.toFloat()), height.toFloat(), r, r, p)
    }
}
