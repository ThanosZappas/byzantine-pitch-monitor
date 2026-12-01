package app.pitchmonitor.byz

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the tuner shows: the nearest scale note, the sung pitch and how far it is from the note. */
class TunerReading(val name: String, val cents: Double, val deviation: Double)

/**
 * The tuner card above the graph: the nearest note in large letters (GFS Didot), the deviation
 * (in moria for Byzantine modes, in cents for European scales), the frequency and a needle.
 */
/** A note name: letters, an optional sharp or flat, an optional octave number (dropped in the tuner). */
private val NOTE = Regex("^(.*?)([♯♭]?)(-?\\d+)?$")

class TunerView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    /** The graph whose reading is shown. */
    var source: PitchView? = null
    var byzantine = true
    var showHz = false
    var a4 = 440
    var silentText = ""

    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 46f * sp; typeface = Fonts.display(context) }
    private val devPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 20f * sp; typeface = Fonts.ui(context, Fonts.BOLD) }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * sp; typeface = Fonts.ui(context, Fonts.MEDIUM); textAlign = Paint.Align.RIGHT
    }
    private val silentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * sp; typeface = Fonts.ui(context, Fonts.MEDIUM) }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f * dp; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private var text = 0
    private var muted = 0
    private var strong = 0
    private var needleColor = 0
    private var soft = 0

    private var shown: TunerReading? = null
    private var shownAt = 0L
    private var needle = 0f

    fun setPalette(p: Palette) {
        text = p.onSurface
        muted = p.muted
        // The tuner follows the app colour: full strength when in tune, quieter when not.
        strong = p.primaryText
        needleColor = p.primary
        soft = p.onSurfaceVariant
        tickPaint.color = Colors.alpha(p.muted, 0.6f)
        background = p.rounded(p.surfaceContainer, 22f, dp, stroke = p.line)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        source?.reading?.let { shown = it; shownAt = now }
        // Keep the last note a moment after the voice stops, then show the hint.
        val r = shown?.takeIf { now - shownAt < 700 }
        val w = width.toFloat()
        val h = height.toFloat()
        val padX = 16 * dp
        val noteCol = 108 * dp

        // The note without its octave number; a sharp or flat is drawn by hand (GFS Didot has
        // neither sign), upright and raised beside the letters, so Do and Do♯ are the same size.
        val m = NOTE.matchEntire(r?.name ?: shown?.name ?: "—")
        val letters = m?.groupValues?.get(1)?.ifEmpty { null } ?: (r?.name ?: shown?.name ?: "—")
        val sign = m?.groupValues?.get(2).orEmpty()
        notePaint.textSize = 46f * sp
        fun signW() = if (sign.isEmpty()) 0f else notePaint.textSize * 0.42f
        while (notePaint.measureText(letters) + signW() > noteCol - 14 * dp && notePaint.textSize > 24 * sp) notePaint.textSize -= sp
        val color = if (r != null) text else Colors.alpha(muted, 0.55f)
        notePaint.color = color
        notePaint.getTextBounds("H", 0, 1, capBounds)
        val cap = capBounds.height().toFloat()
        val baseline = h / 2 + cap / 2
        canvas.drawText(letters, padX, baseline, notePaint)
        if (sign.isNotEmpty()) {
            val sx = padX + notePaint.measureText(letters) + notePaint.textSize * 0.07f
            val sh = notePaint.textSize * 0.56f
            drawSign(canvas, sign == "♯", sx, baseline - cap - notePaint.textSize * 0.02f, sh, color)
        }

        val x0 = padX + noteCol
        val x1 = w - padX
        val inTune = r != null && abs(r.deviation) <= tolerance()
        val accent = if (inTune) needleColor else Colors.alpha(needleColor, 0.6f)

        // Deviation and frequency.
        val rowY = h / 2 - 6 * dp
        if (r != null) {
            devPaint.color = if (inTune) strong else soft
            canvas.drawText(deviationText(r.deviation), x0, rowY, devPaint)
            subPaint.color = muted
            canvas.drawText(detailText(r.cents), x1, rowY, subPaint)
        } else {
            silentPaint.color = muted
            canvas.drawText(silentText, x0, rowY, silentPaint)
        }

        // Needle: ±50 cents, a tick every 10, the in-tune zone around the centre.
        val ny = h / 2 + 14 * dp
        val mid = (x0 + x1) / 2
        val half = (x1 - x0) / 2
        val zone = (tolerance() / 50.0 * half).toFloat()
        fill.color = Colors.alpha(if (r != null) needleColor else muted, if (inTune) 0.24f else 0.12f)
        rect.set(mid - zone, ny - 7 * dp, mid + zone, ny + 7 * dp)
        canvas.drawRoundRect(rect, 6 * dp, 6 * dp, fill)
        for (k in -5..5) {
            val x = mid + half * k / 5f
            val len = if (k == 0) 5f * dp else 2.5f * dp
            canvas.drawLine(x, ny - len, x, ny + len, tickPaint)
        }
        if (r != null) {
            val target = (r.deviation.coerceIn(-50.0, 50.0) / 50.0).toFloat()
            needle += (target - needle) * 0.35f
            val x = mid + needle * half
            fill.color = Colors.alpha(accent, 0.28f)
            rect.set(x - 4.5f * dp, ny - 13 * dp, x + 4.5f * dp, ny + 13 * dp)
            canvas.drawRoundRect(rect, 4.5f * dp, 4.5f * dp, fill)
            fill.color = accent
            rect.set(x - 1.5f * dp, ny - 11 * dp, x + 1.5f * dp, ny + 11 * dp)
            canvas.drawRoundRect(rect, 1.5f * dp, 1.5f * dp, fill)
        }
        postInvalidateOnAnimation()
    }

    private val capBounds = android.graphics.Rect()
    private val signPath = android.graphics.Path()

    /** An upright sharp (two stems, two rising bars) or flat, [h] tall, top-left at ([x], [y]). */
    private fun drawSign(canvas: Canvas, sharp: Boolean, x: Float, y: Float, h: Float, color: Int) {
        val u = h / 100f
        fill.color = color
        if (sharp) {
            rect.set(x + 17 * u, y + 4 * u, x + 24 * u, y + 96 * u); canvas.drawRoundRect(rect, 2 * u, 2 * u, fill)
            rect.set(x + 38 * u, y, x + 45 * u, y + 92 * u); canvas.drawRoundRect(rect, 2 * u, 2 * u, fill)
            for (top in floatArrayOf(36f, 66f)) {
                signPath.reset()
                signPath.moveTo(x + 4 * u, y + top * u); signPath.lineTo(x + 58 * u, y + (top - 12) * u)
                signPath.lineTo(x + 58 * u, y + (top + 2) * u); signPath.lineTo(x + 4 * u, y + (top + 14) * u); signPath.close()
                canvas.drawPath(signPath, fill)
            }
        } else {
            rect.set(x + 10 * u, y, x + 17 * u, y + 100 * u); canvas.drawRoundRect(rect, 2 * u, 2 * u, fill)
            signPath.reset()
            signPath.moveTo(x + 17 * u, y + 62 * u)
            signPath.cubicTo(x + 34 * u, y + 46 * u, x + 58 * u, y + 50 * u, x + 50 * u, y + 70 * u)
            signPath.cubicTo(x + 44 * u, y + 84 * u, x + 28 * u, y + 94 * u, x + 17 * u, y + 100 * u)
            signPath.lineTo(x + 17 * u, y + 90 * u)
            signPath.cubicTo(x + 30 * u, y + 82 * u, x + 44 * u, y + 70 * u, x + 38 * u, y + 63 * u)
            signPath.cubicTo(x + 33 * u, y + 57 * u, x + 24 * u, y + 64 * u, x + 17 * u, y + 72 * u)
            signPath.close()
            canvas.drawPath(signPath, fill)
        }
    }

    /** In tune within one morio (Byzantine) or 10 cents (European). */
    private fun tolerance() = if (byzantine) Pitch.CENTS_PER_MORIO else 10.0

    private fun deviationText(cents: Double): String =
        if (byzantine) String.format(Locale.US, "%+.1f μ", cents / Pitch.CENTS_PER_MORIO).replace("+0.0", "0.0").replace("-0.0", "0.0")
        else String.format(Locale.US, "%+d¢", cents.roundToInt()).replace("+0", "0")

    /** "293.9 Hz · D4 +3¢" (the frequency only when chosen; the European note for Byzantine modes). */
    private fun detailText(cents: Double): String {
        val parts = ArrayList<String>(2)
        if (showHz) parts += String.format(Locale.US, "%.1f Hz", Pitch.centsToHz(cents))
        if (byzantine) {
            val fromA4 = cents - Pitch.calibration(a4)
            val n = Math.round(fromA4 / 100.0).toInt()
            val midi = 69 + n
            val pc = Math.floorMod(midi, 12)
            val (letter, acc) = Names.chromatic(pc, flats = false)
            val off = (fromA4 - n * 100).roundToInt()
            parts += Names.LETTERS[letter] + Names.accidental(acc) + (Math.floorDiv(midi, 12) - 1) +
                " " + (if (off > 0) "+$off" else off.toString()) + "¢"
        }
        return parts.joinToString("  ·  ")
    }
}
