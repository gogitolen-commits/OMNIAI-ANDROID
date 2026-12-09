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

internal object Palette {
    val background = Color.rgb(13, 8, 31)
    val surface = Color.rgb(29, 20, 58)
    val elevated = Color.rgb(53, 31, 91)
    val outline = Color.rgb(91, 62, 139)
    val text = Color.rgb(246, 243, 255)
    val muted = Color.rgb(181, 174, 202)
    val accent = Color.rgb(183, 125, 255)
    val onAccent = Color.rgb(36, 22, 63)
    val cyan = Color.rgb(62, 239, 255)
    val onCyan = Color.rgb(6, 37, 51)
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
    BACK, MORE, PLUS, CHAT, ANDROID, ACCOUNT, MIC, SEND, SPARK, SETTINGS, WIFI, BLUETOOTH, CLOCK, CHEVRON, BATTERY, FOLDER, CAMERA, PHOTO, SCREEN, STOP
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
    val colors = when {
        selected -> intArrayOf(0xFF6037A4.toInt(), 0xFF215675.toInt())
        strong -> intArrayOf(0xFF4C2385.toInt(), 0xFF261641.toInt())
        else -> intArrayOf(0xFF2C2151.toInt(), 0xFF211739.toInt())
    }
    val edge = if (selected) Palette.cyan else if (strong) Palette.accent else Palette.outline
    val face = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
        cornerRadius = radius * resources.displayMetrics.density
        setStroke(resources.displayMetrics.density.toInt().coerceAtLeast(1), edge)
    }
    return RippleDrawable(ColorStateList.valueOf(0x28FFFFFF), face, rounded(Color.WHITE, radius))
}

internal class GalaxyBackground : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val curve = Path()

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.drawColor(Palette.background)
        glow(canvas, w * .91f, -h * .02f, w * .78f, 0x554437D1, w, h)
        glow(canvas, -.18f * w, .92f * h, w * .62f, 0x704C1C92, w, h)
        glow(canvas, 1.08f * w, 1.04f * h, w * .45f, 0x702D5DBB, w, h)
        paint.shader = LinearGradient(w * .48f, h * .25f, w, 0f,
            intArrayOf(0x00382B86, 0x804671E8.toInt(), 0x0059C8FF), null, Shader.TileMode.CLAMP)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.1f
        curve.reset()
        curve.moveTo(w * .43f, h * .21f)
        curve.quadTo(w * .69f, h * .038f, w, -h * .028f)
        canvas.drawPath(curve, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    private fun glow(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, w: Float, h: Float) {
        paint.shader = RadialGradient(x, y, radius, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun getOpacity() = PixelFormat.OPAQUE
}

private val infinity = Path().apply {
    moveTo(0f, 0f)
    cubicTo(-8f, -13f, -18f, -15f, -21f, -5f)
    cubicTo(-25f, 9f, -13f, 16f, 0f, 0f)
    cubicTo(13f, -16f, 25f, -9f, 21f, 5f)
    cubicTo(18f, 15f, 8f, 13f, 0f, 0f)
    close()
}

private val infinityGradient = LinearGradient(-22f, -12f, 22f, 12f,
    intArrayOf(Palette.accent, 0xFF6857FF.toInt(), Palette.cyan), null, Shader.TileMode.CLAMP)
private val infinityStrokes = floatArrayOf(10f, 7.5f, 5.3f, 1.3f)
private val infinityOpacities = intArrayOf(28, 54, 245, 185)

internal fun drawInfinity(canvas: Canvas, x: Float, y: Float, radius: Float, paint: Paint) {
    canvas.save()
    canvas.translate(x, y)
    canvas.scale(radius / 22f, radius / 22f)
    paint.style = Paint.Style.STROKE
    paint.strokeCap = Paint.Cap.ROUND
    paint.strokeJoin = Paint.Join.ROUND
    paint.shader = infinityGradient
    for (index in infinityStrokes.indices) {
        paint.strokeWidth = infinityStrokes[index]
        paint.alpha = infinityOpacities[index]
        canvas.drawPath(infinity, paint)
    }
    paint.shader = null
    paint.alpha = 255
    canvas.restore()
}

internal class OmniaiMark(context: android.content.Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        drawInfinity(canvas, width / 2f, height / 2f, minOf(width, height) * .39f, paint)
    }
}
