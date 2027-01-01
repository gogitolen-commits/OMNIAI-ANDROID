package com.omniai.app

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.view.Gravity
import android.content.Context

internal object Palette {
    val background = 0xff08090D.toInt()
    val surface = 0xff15161D.toInt()
    val elevated = 0xff20212B.toInt()
    val outline = 0xff33343E.toInt()
    val text = 0xffF7F7FA.toInt()
    val muted = 0xffB8B8C8.toInt()
    val accent = 0xffB9AEFF.toInt()
    val onAccent = 0xff100E1C.toInt()
    val cyan = 0xffB9AEFF.toInt()
    val onCyan = 0xff100E1C.toInt()
}

internal fun View.rounded(color: Int, radius: Int, border: Int = Color.TRANSPARENT) =
    GradientDrawable().apply {
        cornerRadius = radius * resources.displayMetrics.density
        setColor(color)
        if (border != Color.TRANSPARENT) setStroke(resources.displayMetrics.density.toInt().coerceAtLeast(1), border)
    }

internal fun View.pressedSurface(color: Int, radius: Int, border: Int = Color.TRANSPARENT) =
    RippleDrawable(ColorStateList.valueOf(0x24FFFFFF), rounded(color, radius, border), rounded(Color.WHITE, radius))

internal enum class Icon {
    BACK, MORE, PLUS, CHAT, ANDROID, ACCOUNT, MIC, SEND, SPARK, SETTINGS, WIFI, BLUETOOTH, CLOCK, CHEVRON, BATTERY, FOLDER, CAMERA, PHOTO, SCREEN, STOP, MENU, KEYBOARD, LAYERS, PIN
}

internal class Glyph(context: android.content.Context, private val icon: Icon, private val tint: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        strokeWidth = 1.7f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = minOf(width, height).toFloat()
        canvas.save()
        canvas.translate((width - side) / 2, (height - side) / 2)
        canvas.scale(side / 24, side / 24)
        when (icon) {
            Icon.CAMERA -> {
                canvas.drawRoundRect(2f, 7f, 22f, 20f, 3f, 3f, paint)
                lines(canvas, 7f, 7f, 9f, 4f, 15f, 4f, 17f, 7f)
                canvas.drawCircle(12f, 13f, 3.4f, paint)
            }
            Icon.PHOTO -> {
                canvas.drawRoundRect(3f, 3f, 21f, 21f, 3f, 3f, paint)
                canvas.drawCircle(8f, 8f, 1.5f, paint)
                lines(canvas, 4f, 18f, 9f, 13f, 12f, 16f, 16f, 11f, 20f, 15f)
            }
            Icon.SCREEN -> {
                canvas.drawRoundRect(2f, 4f, 22f, 17f, 2f, 2f, paint)
                lines(canvas, 12f, 17f, 12f, 21f)
                lines(canvas, 8f, 21f, 16f, 21f)
            }
            Icon.STOP -> {
                canvas.drawCircle(12f, 12f, 9f, paint)
                canvas.drawRoundRect(9f, 9f, 15f, 15f, 1f, 1f, paint)
            }
            Icon.BACK -> {
                lines(canvas, 14.5f, 5.5f, 8f, 12f, 14.5f, 18.5f)
                canvas.drawLine(8f, 12f, 20f, 12f, paint)
            }
            Icon.MORE -> {
                paint.style = Paint.Style.FILL
                for (x in listOf(5f, 12f, 19f)) canvas.drawCircle(x, 12f, 1.65f, paint)
                paint.style = Paint.Style.STROKE
            }
            Icon.PLUS -> {
                canvas.drawLine(5f, 12f, 19f, 12f, paint)
                canvas.drawLine(12f, 5f, 12f, 19f, paint)
            }
            Icon.CHAT -> {
                canvas.drawRoundRect(3f, 4.5f, 21f, 17.5f, 4f, 4f, paint)
                lines(canvas, 6.5f, 17.5f, 6.5f, 21f, 12f, 17.5f)
                canvas.drawLine(8f, 10.5f, 16f, 10.5f, paint)
            }
            Icon.ANDROID -> {
                canvas.drawRoundRect(6f, 2.5f, 18f, 21.5f, 2.8f, 2.8f, paint)
                canvas.drawLine(10f, 17.7f, 14f, 17.7f, paint)
            }
            Icon.ACCOUNT -> {
                canvas.drawCircle(12f, 7.5f, 3.5f, paint)
                canvas.drawArc(4f, 13f, 20f, 25f, 180f, 180f, false, paint)
            }
            Icon.MIC -> {
                canvas.drawRoundRect(9f, 2.7f, 15f, 14.5f, 3f, 3f, paint)
                canvas.drawArc(5.5f, 6f, 18.5f, 18.2f, 0f, 180f, false, paint)
                canvas.drawLine(12f, 18.2f, 12f, 21.5f, paint)
                canvas.drawLine(9f, 21.5f, 15f, 21.5f, paint)
            }
            Icon.SEND -> {
                lines(canvas, 5f, 11f, 12f, 4f, 19f, 11f)
                canvas.drawLine(12f, 4.5f, 12f, 20f, paint)
            }
            Icon.SPARK -> {
                paint.style = Paint.Style.FILL
                path.reset()
                path.moveTo(12.5f, 2.5f)
                path.cubicTo(13.8f, 8.35f, 16.1f, 10.5f, 21.5f, 12f)
                path.cubicTo(16.1f, 13.5f, 13.8f, 15.65f, 12.5f, 21.5f)
                path.cubicTo(11.1f, 15.65f, 9f, 13.5f, 3.5f, 12f)
                path.cubicTo(9f, 10.5f, 11.1f, 8.35f, 12.5f, 2.5f)
                path.close()
                canvas.drawPath(path, paint)
                canvas.drawCircle(20f, 4.2f, 1.5f, paint)
                paint.style = Paint.Style.STROKE
            }
            Icon.SETTINGS -> {
                canvas.drawCircle(12f, 12f, 3.1f, paint)
                for (index in 0..7) {
                    canvas.save()
                    canvas.rotate(index * 45f, 12f, 12f)
                    canvas.drawLine(12f, 3.5f, 12f, 6f, paint)
                    canvas.restore()
                }
                canvas.drawCircle(12f, 12f, 6.9f, paint)
            }
            Icon.WIFI -> {
                canvas.drawArc(1.5f, 5f, 22.5f, 22f, 224f, 92f, false, paint)
                canvas.drawArc(5.5f, 9.5f, 18.5f, 21f, 222f, 96f, false, paint)
                canvas.drawArc(9f, 13.5f, 15f, 19f, 222f, 96f, false, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(12f, 19.3f, 1.15f, paint)
                paint.style = Paint.Style.STROKE
            }
            Icon.BLUETOOTH -> {
                lines(canvas, 5.5f, 6.5f, 18f, 16.5f, 12f, 22f, 12f, 2f, 18f, 7.5f, 5.5f, 17.5f)
            }
            Icon.CLOCK -> {
                canvas.drawCircle(12f, 12f, 8.5f, paint)
                lines(canvas, 12f, 7f, 12f, 12.2f, 15.5f, 14.3f)
            }
            Icon.CHEVRON -> lines(canvas, 9f, 6f, 15f, 12f, 9f, 18f)
            Icon.BATTERY -> {
                canvas.drawRoundRect(2.5f, 6f, 20.5f, 18f, 2f, 2f, paint)
                canvas.drawLine(22f, 10f, 22f, 14f, paint)
                lines(canvas, 12.5f, 8f, 9.5f, 12.5f, 13.5f, 12.5f, 11f, 16f)
            }
            Icon.FOLDER -> lines(canvas, 3f, 19f, 3f, 5f, 9f, 5f, 12f, 8f, 21f, 8f, 21f, 19f, 3f, 19f)
            Icon.PIN -> {
                lines(canvas,14f,3f,21f,10f,18f,10f,14f,14f,14f,19f,5f,10f,10f,10f,14f,6f,14f,3f)
                canvas.drawLine(4f,20f,9.5f,14.5f,paint)
            }
            Icon.MENU -> for (i in 6..18 step 6) canvas.drawLine(3f,i.toFloat(),21f,i.toFloat(),paint)
            Icon.KEYBOARD -> {
                canvas.drawRoundRect(2f,5f,22f,19f,3f,3f,paint)
                for(i in 6..18 step 4) canvas.drawPoint(i.toFloat(),10f,paint)
                canvas.drawLine(8f,14f,16f,14f,paint)
            }
            Icon.LAYERS -> {
                lines(canvas,2f,8f,12f,3f,22f,8f,12f,13f,2f,8f)
                for (y in listOf(12f,16f)) lines(canvas,2f,y,12f,y+5f,22f,y)
            }
        }
        canvas.restore()
    }

    private fun lines(canvas: Canvas, vararg points: Float) {
        path.reset()
        path.moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) path.lineTo(points[i], points[i + 1])
        canvas.drawPath(path, paint)
    }
}

internal fun View.neonPanel(radius: Int, strong: Boolean = false, selected: Boolean = false): Drawable {
    return pressedSurface(if (selected || strong) Palette.elevated else Palette.surface,
        radius.coerceAtMost(16), if (selected) Palette.accent else Palette.outline)
}

internal class GalaxyBackground : android.graphics.drawable.ColorDrawable(Palette.background)

internal class OmniaiMark(context: Context) : View(context) {
    private val knot = context.getDrawable(R.drawable.omniai_knot)!!.mutate()
    override fun onDraw(canvas: Canvas) {
        val d = minOf(width,height)
        knot.setBounds((width-d)/2,(height-d)/2,(width+d)/2,(height+d)/2)
        knot.draw(canvas)
    }
}

internal fun bottomTabs(ctx: Context, active: Int, select: (Int) -> Unit) = LinearLayout(ctx).apply {
    fun px(n: Int) = (n * resources.displayMetrics.density).toInt()
    orientation = LinearLayout.VERTICAL
    setBackgroundColor(Palette.background)
    addView(View(ctx).apply { setBackgroundColor(Palette.outline) }, -1, 1)
    addView(LinearLayout(ctx).apply {
        val tabs = listOf("Voix" to Icon.MIC, "Chat" to Icon.CHAT, "Studio" to Icon.LAYERS, "Espace" to Icon.ACCOUNT)
        tabs.forEachIndexed { i, (name, symbol) ->
            val tint = if (active == i) Palette.accent else Palette.text
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isSelected = active == i
                isFocusable = true
                contentDescription = name
                minimumHeight = px(64)
                setPadding(0,px(8),0,px(7))
                background = pressedSurface(Color.TRANSPARENT, 18)
                addView(Glyph(ctx,symbol,tint), px(23), px(23))
                addView(TextView(ctx).apply {
                    text = name
                    gravity = Gravity.CENTER
                    textSize = 12f
                    setTextColor(tint)
                    setPadding(0,px(3),0,0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                setOnClickListener { select(i) }
            },LinearLayout.LayoutParams(0,-2,1f))
        }
    }, -1,-2)
}

internal class Dawn : Drawable() {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ridge = Path()
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        brush.shader = RadialGradient(w*.54f,h*.45f,w*.61f,intArrayOf(0xffffdf9d.toInt(),0xffffaa99.toInt(),0xff9285bb.toInt()),null,Shader.TileMode.CLAMP)
        canvas.drawRect(bounds,brush)
        brush.shader = null
        brush.color = 0xfffff5cc.toInt()
        canvas.drawCircle(w*.54f,h*.44f,h*.11f,brush)
        for (j in 0..3) {
            ridge.reset()
            ridge.moveTo(0f,h)
            for (i in 0..120) {
                val t = i/120f
                val y = .45f+j*.10f+.08f*kotlin.math.sin(9f*t+j*2f)+.03f*kotlin.math.cos(t*24f+j)+.006f*kotlin.math.sin(i*4f)
                ridge.lineTo(t*w,h*y)
            }
            ridge.lineTo(w,h)
            ridge.close()
            brush.color = when (j) {
                0 -> 0xff997493.toInt()
                1 -> 0xff695982.toInt()
                2 -> 0xff43385b.toInt()
                else -> 0xff221e36.toInt()
            }
            canvas.drawPath(ridge,brush)
        }
        brush.shader = LinearGradient(0f,h*.45f,0f,h,0x00171822,0xff171822.toInt(),Shader.TileMode.CLAMP)
        canvas.drawRect(bounds,brush)
        brush.shader = null
    }
    override fun getOutline(outline: android.graphics.Outline) {
        outline.setRoundRect(bounds,bounds.height()*.12f)
    }
    override fun setAlpha(alpha: Int) { brush.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { brush.colorFilter = colorFilter }
    @Suppress("DEPRECATION")
    override fun getOpacity() = PixelFormat.OPAQUE
}

internal fun View.fitSystemEdges() {
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
            androidx.core.view.WindowInsetsCompat.Type.ime() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
        view.setPadding(bars.left,bars.top,bars.right,bars.bottom)
        insets
    }
}
