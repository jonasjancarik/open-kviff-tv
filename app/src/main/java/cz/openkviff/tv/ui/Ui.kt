package cz.openkviff.tv.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import coil3.size.Size
import coil3.transform.Transformation
import cz.openkviff.tv.R
import java.util.Locale

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

/** Left edge of all catalog content, just right of the collapsed menu. */
const val CONTENT_START = 64

private val CZ = Locale("cs", "CZ")
fun String.upper(): String = uppercase(CZ)

object Fonts {
    private var wide: Typeface? = null

    /** The wide bold face used for headings, labels and buttons. Loaded once (30 kB). */
    fun wide(ctx: Context): Typeface = wide
        ?: (runCatching { ResourcesCompat.getFont(ctx, R.font.archivo_expanded_bold) }.getOrNull() ?: Typeface.DEFAULT_BOLD)
            .also { wide = it }

    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
}

/** Wide bold text, as used for row titles, card titles and buttons. */
fun TextView.wideText(sizeSp: Float, colorRes: Int = R.color.text) {
    typeface = Fonts.wide(context)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTextColor(ContextCompat.getColor(context, colorRes))
    includeFontPadding = false
}

/** Puts a small icon before the text, tinted like the text. */
fun TextView.startIcon(res: Int, sizeDp: Float, tint: ColorStateList? = textColors) {
    val d = ContextCompat.getDrawable(context, res)?.mutate() ?: return
    val s = context.dp(sizeDp)
    d.setBounds(0, 0, s, s)
    d.setTintList(tint)
    setCompoundDrawablesRelative(d, null, null, null)
    compoundDrawablePadding = context.dp(5)
}

/**
 * Crops an image to an exact size and paints its fades into the pixels once, while it is
 * decoded on a background thread. The screen then draws one plain bitmap instead of the
 * image plus gradient layers on top, which matters on a TV with little GPU fill rate.
 */
class Shade(
    private val w: Int, private val h: Int, private val kind: Kind, private val bg: Int,
    /** Keep only the top part of the image; below it the fade has already reached the page colour. */
    private val outH: Int = h,
) : Transformation() {
    enum class Kind { HERO, BANNER, DETAIL }

    override val cacheKey = "shade-$kind-$w-$h-$outH-$bg"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        // Blend in full colour (gradients over a 16-bit canvas come out grey on this TV),
        // then copy down to 16-bit with dithering so the dark fades don't band.
        val work = Bitmap.createBitmap(w, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(work)
        val scale = maxOf(w / input.width.toFloat(), h / input.height.toFloat())
        val dw = input.width * scale
        val dh = input.height * scale
        val l = (w - dw) / 2f
        val t = when (kind) { Kind.HERO, Kind.DETAIL -> 0f; Kind.BANNER -> (h - dh) / 2f }
        c.drawBitmap(input, null, RectF(l, t, l + dw, t + dh), Paint(Paint.FILTER_BITMAP_FLAG))

        val p = Paint(Paint.DITHER_FLAG)
        fun bgA(a: Int) = (a shl 24) or (bg and 0xFFFFFF)
        fun fill(shader: Shader) { p.shader = shader; c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p) }
        fun solid(from: Float) { c.drawRect(0f, from, w.toFloat(), h.toFloat(), Paint().apply { color = bg }) }
        when (kind) {
            Kind.HERO -> {
                c.drawColor(bgA(0x60))
                fill(LinearGradient(0f, 0f, w * 0.7f, 0f, intArrayOf(bgA(0xE0), bgA(0x80), bgA(0)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP))
                fill(LinearGradient(0f, h * 0.45f, 0f, h * 0.72f, bgA(0), bgA(0xFF), Shader.TileMode.CLAMP))
                solid(h * 0.72f)
            }
            Kind.BANNER ->
                fill(LinearGradient(0f, 0f, w * 0.6f, 0f, intArrayOf(bgA(0xE6), bgA(0x90), bgA(0)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP))
            Kind.DETAIL -> {
                c.drawColor(bgA(0x30))
                fill(LinearGradient(0f, h * 0.35f, 0f, h * 0.97f, bgA(0), bgA(0xFF), Shader.TileMode.CLAMP))
                solid(h * 0.97f)
            }
        }
        val out = Bitmap.createBitmap(w, outH, Bitmap.Config.RGB_565)
        Canvas(out).drawBitmap(work, 0f, 0f, Paint(Paint.DITHER_FLAG))
        work.recycle()
        return out
    }
}

/**
 * A window background of three flat stripes: the dark surroundings and the panel in the
 * middle. Each pixel is filled once, instead of the panel being painted over a full dark fill.
 */
class PanelBackground(private val outside: Int, private val panel: Int, private val panelW: Int) :
    android.graphics.drawable.Drawable() {
    private val paint = Paint()
    override fun draw(c: Canvas) {
        val b = bounds
        val l = b.left + (b.width() - panelW) / 2f
        val r = l + panelW
        paint.color = outside
        c.drawRect(b.left.toFloat(), b.top.toFloat(), l, b.bottom.toFloat(), paint)
        c.drawRect(r, b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), paint)
        paint.color = panel
        c.drawRect(l, b.top.toFloat(), r, b.bottom.toFloat(), paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}
