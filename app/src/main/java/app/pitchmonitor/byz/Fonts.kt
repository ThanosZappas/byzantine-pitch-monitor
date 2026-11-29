package app.pitchmonitor.byz

import android.content.Context
import android.graphics.Typeface
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat

/**
 * The app's two typefaces: GFS Didot for display text (mode names, the sung note, page titles)
 * and Manrope for everything else (set app-wide in the theme; here at chosen weights).
 */
object Fonts {
    const val REGULAR = 400
    const val MEDIUM = 500
    const val SEMIBOLD = 600
    const val BOLD = 700

    private var didot: Typeface? = null
    private var manrope: Typeface? = null
    private val weights = HashMap<Int, Typeface>()

    fun display(c: Context): Typeface =
        didot ?: (ResourcesCompat.getFont(c, R.font.gfs_didot) ?: Typeface.SERIF).also { didot = it }

    fun ui(c: Context, weight: Int = REGULAR): Typeface = weights.getOrPut(weight) {
        val family = manrope ?: (ResourcesCompat.getFont(c, R.font.manrope_family) ?: Typeface.DEFAULT).also { manrope = it }
        Typeface.create(family, weight, false)
    }
}

/** Sets this text in Manrope at [weight]. */
fun TextView.weight(weight: Int): TextView { typeface = Fonts.ui(context, weight); return this }

/** Sets this text in GFS Didot. */
fun TextView.display(): TextView { typeface = Fonts.display(context); return this }
