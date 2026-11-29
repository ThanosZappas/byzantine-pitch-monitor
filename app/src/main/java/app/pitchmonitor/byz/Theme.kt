package app.pitchmonitor.byz

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Colour maths without Android classes, so it can be unit-tested. */
object Colors {
    fun a(c: Int) = (c ushr 24) and 0xFF
    fun r(c: Int) = (c shr 16) and 0xFF
    fun g(c: Int) = (c shr 8) and 0xFF
    fun b(c: Int) = c and 0xFF
    fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    fun alpha(c: Int, a: Float) = ((a * 255).toInt().coerceIn(0, 255) shl 24) or (c and 0xFFFFFF)

    /** [a] moved towards [b] by [t] (0 = a, 1 = b). */
    fun blend(a: Int, b: Int, t: Float): Int = rgb(
        (r(a) + (r(b) - r(a)) * t).toInt(), (g(a) + (g(b) - g(a)) * t).toInt(), (b(a) + (b(b) - b(a)) * t).toInt(),
    )

    private fun channel(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun luminance(c: Int) = 0.2126 * channel(r(c)) + 0.7152 * channel(g(c)) + 0.0722 * channel(b(c))

    /** WCAG contrast ratio (1..21). */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** [fg], darkened or lightened as little as needed to reach [ratio] against every colour in [bgs]. */
    fun ensure(fg: Int, ratio: Double, vararg bgs: Int): Int {
        if (bgs.all { contrast(fg, it) >= ratio }) return fg
        val towardWhite = bgs.sumOf { luminance(it) } / bgs.size < 0.35
        val target = if (towardWhite) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        var t = 0.05f
        while (t < 1f) {
            val c = blend(fg, target, t)
            if (bgs.all { contrast(c, it) >= ratio }) return c
            t += 0.05f
        }
        return target
    }

    /** [fg] (with alpha) painted over the opaque [bg]. */
    fun over(fg: Int, bg: Int): Int {
        val t = a(fg) / 255f
        return blend(bg, fg or (0xFF shl 24), t)
    }

    /** The opposite hue of [c] (for a trace that stands apart from the app colour); null for greys. */
    fun complement(c: Int, saturation: Float, value: Float): Int? {
        val hsv = FloatArray(3)
        val r = r(c) / 255f; val g = g(c) / 255f; val b = b(c) / 255f
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
        if (mx == 0f || d / mx < 0.15f) return null
        var h = when (mx) { r -> 60 * (((g - b) / d) % 6); g -> 60 * ((b - r) / d + 2); else -> 60 * ((r - g) / d + 4) }
        if (h < 0) h += 360f
        hsv[0] = (h + 180f) % 360f; hsv[1] = saturation; hsv[2] = value
        // HSV to RGB.
        val cc = value * saturation
        val x = cc * (1 - kotlin.math.abs((hsv[0] / 60f) % 2 - 1))
        val m = value - cc
        val (rr, gg, bb) = when ((hsv[0] / 60).toInt()) {
            0 -> Triple(cc, x, 0f); 1 -> Triple(x, cc, 0f); 2 -> Triple(0f, cc, x)
            3 -> Triple(0f, x, cc); 4 -> Triple(x, 0f, cc); else -> Triple(cc, 0f, x)
        }
        return rgb(((rr + m) * 255).toInt(), ((gg + m) * 255).toInt(), ((bb + m) * 255).toInt())
    }

    /** Black or white, whichever reads better on [bg]. */
    fun on(bg: Int): Int = if (contrast(0xFFFFFFFF.toInt(), bg) >= contrast(0xFF000000.toInt(), bg)) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()

    const val AA_TEXT = 4.5
    const val AA_UI = 3.0
}

/**
 * Colour roles of one theme + app colour, named after Material 3 roles. Every text role is
 * corrected to at least 4.5:1 against the surfaces it sits on, and every control/graphic role to
 * at least 3:1 (WCAG 2.1 AA).
 */
class Palette private constructor(private val base: Base, val accent: Int) {
    class Base(
        val dark: Boolean,
        val surface: Int, val surfaceContainer: Int, val surfaceContainerHigh: Int, val raised: Int,
        val onSurface: Int, val onSurfaceVariant: Int,
        val graphBg: Int, val bar: Int, val chipFill: Int, val infoFill: Int,
        val label: Int, val labelStrong: Int,
        val defaultPitch: Int, val defaultBeats: Int, val defaultMetronome: Int,
        val defaultScale: IntArray, val defaultChromatic: IntArray,
    )

    val dark = base.dark

    // Surfaces
    val surface = base.surface
    val surfaceContainer = base.surfaceContainer
    val surfaceContainerHigh = base.surfaceContainerHigh
    val onSurface = Colors.ensure(base.onSurface, 7.0, surface, surfaceContainer, surfaceContainerHigh)
    val onSurfaceVariant = Colors.ensure(base.onSurfaceVariant, Colors.AA_TEXT, surface, surfaceContainer, surfaceContainerHigh)
    val outline = Colors.ensure(Colors.blend(onSurface, surface, 0.55f), Colors.AA_UI, surface, surfaceContainer)
    val outlineVariant = Colors.blend(onSurface, surfaceContainer, if (dark) 0.82f else 0.86f)

    /** Floating surfaces: the dock, bottom sheets, the side panel. */
    val raised = base.raised
    /** Hairline borders of cards, keys and sheets (decorative). */
    val line = Colors.alpha(base.onSurface, if (dark) 0.10f else 0.10f)
    /** Quiet fill of keys, icon buttons and off switches (decorative). */
    val soft = Colors.alpha(base.onSurface, if (dark) 0.06f else 0.05f)
    /** Muted text (overlines, secondary lines): the faintest that still reads at 4.5:1. */
    val muted = Colors.ensure(Colors.blend(base.onSurface, surface, if (dark) 0.5f else 0.45f), Colors.AA_TEXT,
        surface, surfaceContainer, raised, Colors.over(soft, raised))

    // App colour
    val primary = Colors.ensure(if (dark) accent else Colors.blend(accent, 0xFF000000.toInt(), 0.32f),
        Colors.AA_UI, surface, surfaceContainer, base.bar)
    val primaryText = Colors.ensure(primary, Colors.AA_TEXT, surface, surfaceContainer, surfaceContainerHigh)
    /** Text on the app colour: a deep tint of the theme rather than plain black, or white. */
    val onPrimary: Int = if (Colors.on(primary) == 0xFFFFFFFF.toInt()) 0xFFFFFFFF.toInt() else {
        val deep = if (dark) Colors.blend(base.surface, 0xFF000000.toInt(), 0.45f) else base.onSurface
        var c = deep
        var t = 0f
        while (Colors.contrast(c, primary) < Colors.AA_TEXT && t < 1f) { t += 0.1f; c = Colors.blend(deep, 0xFF000000.toInt(), t) }
        c
    }
    val primaryContainer = Colors.blend(accent, surfaceContainer, if (dark) 0.72f else 0.80f)
    val onPrimaryContainer = Colors.ensure(Colors.blend(accent, base.onSurface, 0.45f), Colors.AA_TEXT, primaryContainer)
    val secondaryContainer = Colors.blend(accent, surface, if (dark) 0.78f else 0.84f)
    val onSecondaryContainer = Colors.ensure(Colors.blend(accent, base.onSurface, 0.55f), Colors.AA_TEXT, secondaryContainer)

    // Selection (chosen scale, chips, rail): a tint of the app colour with a stronger border.
    val selBg = Colors.alpha(primary, if (dark) 0.16f else 0.10f)
    val selBorder = Colors.alpha(primary, if (dark) 0.55f else 0.75f)
    val selFg = Colors.ensure(if (dark) Colors.blend(accent, base.onSurface, 0.6f) else base.onSurface, Colors.AA_TEXT,
        Colors.over(selBg, raised), Colors.over(selBg, surfaceContainer), Colors.over(selBg, surface))
    /** Pale app-colour fill behind values (slider value pills). */
    val accentSoft = Colors.alpha(primary, if (dark) 0.14f else 0.10f)
    /** App-colour text on the quiet key fill (dock keys) and on raised surfaces. */
    val accentOnSoft = Colors.ensure(primary, Colors.AA_TEXT, Colors.over(soft, raised), Colors.over(accentSoft, surfaceContainer), raised)
    /** Tuner: in tune (green) and off (amber), readable on cards. */
    val good = Colors.ensure(if (dark) 0xFF57D38C.toInt() else 0xFF1E8E50.toInt(), Colors.AA_TEXT, surfaceContainer, surface)
    val warn = Colors.ensure(if (dark) 0xFFF5B14C.toInt() else 0xFFB8650A.toInt(), Colors.AA_TEXT, surfaceContainer, surface)

    // Main screen
    val graphBg = base.graphBg
    val bar = base.bar
    val chipFill = base.chipFill
    val chipStroke = Colors.blend(onSurface, bar, if (dark) 0.80f else 0.80f)
    val chipPressed = Colors.blend(onSurface, chipFill, if (dark) 0.85f else 0.90f)
    val infoFill = base.infoFill
    val text = Colors.ensure(base.onSurface, Colors.AA_TEXT, chipFill, bar)
    val infoText = Colors.ensure(base.onSurfaceVariant, Colors.AA_TEXT, infoFill)
    val accentText = Colors.ensure(primary, Colors.AA_TEXT, bar, chipFill)
    val barLine = Colors.ensure(Colors.blend(accent, bar, 0.5f), Colors.AA_UI - 1.5, bar)
    val accentFill = primaryContainer
    val accentFillPressed = Colors.blend(accent, surfaceContainer, if (dark) 0.55f else 0.65f)
    val accentOnFill = onPrimaryContainer
    val axis = Colors.ensure(base.onSurfaceVariant, Colors.AA_UI, graphBg)
    val labelStrong = Colors.ensure(base.labelStrong, Colors.AA_TEXT, graphBg)
    /** The base note's label on the graph, in the app colour. */
    val labelAccent = Colors.ensure(primary, Colors.AA_TEXT, graphBg)
    val label = Colors.ensure(base.label, Colors.AA_TEXT, graphBg)
    val labelFaint = Colors.ensure(Colors.blend(base.label, graphBg, 0.25f), Colors.AA_TEXT, graphBg)
    val moria = Colors.ensure(base.label, Colors.AA_TEXT, graphBg)
    val tuner = Colors.ensure(base.onSurface, Colors.AA_TEXT, graphBg)
    val tick = Colors.ensure(base.onSurfaceVariant, Colors.AA_UI, graphBg)
    val hold = Colors.ensure(base.onSurfaceVariant, Colors.AA_TEXT, graphBg)

    // Default graph colours of this theme (lines are decorative; the pitch trace must stand out).
    val defaultPitch = Colors.ensure(base.defaultPitch, Colors.AA_UI, graphBg)
    val defaultBeats = base.defaultBeats
    val defaultMetronome = base.defaultMetronome
    val defaultScale = base.defaultScale
    val defaultChromatic = base.defaultChromatic

    // Transport icons keep their meaning (red record, green play) at 3:1 on the graph.
    val record = Colors.ensure(0xFFE53935.toInt(), Colors.AA_UI, graphBg)
    val play = Colors.ensure(0xFF43A047.toInt(), Colors.AA_UI, graphBg)
    val stop = Colors.ensure(base.onSurfaceVariant, Colors.AA_UI, graphBg)

    /**
     * Graph colours of a scheme. [GRAPH_APP] follows the app colour; the others are fixed looks.
     * The pitch trace is always at least 3:1 against the graph.
     */
    fun graph(scheme: String): GraphColors {
        val bg = graphBg
        val classicScale = base.defaultScale
        val classicChrom = base.defaultChromatic
        fun chrom(c: Int, g: Int, natural: Int, sharp: Int) =
            IntArray(12) { pc -> when (pc) { 0 -> c; 7 -> g; 2, 4, 5, 9, 11 -> natural; else -> sharp } }
        return when (scheme) {
            GRAPH_CLASSIC -> GraphColors(defaultPitch, base.defaultBeats, base.defaultMetronome, classicScale, classicChrom)
            GRAPH_CONTRAST -> {
                val strong = Colors.ensure(onSurface, 7.0, bg)
                val mid = Colors.blend(strong, bg, 0.5f)
                val faint = Colors.blend(strong, bg, 0.78f)
                GraphColors(Colors.ensure(accent, Colors.AA_TEXT, bg), mid, accent,
                    intArrayOf(strong, mid, mid, mid, mid, mid, mid, faint), chrom(strong, mid, mid, faint))
            }
            GRAPH_WARM -> {
                val tonic = Colors.blend(0xFFC8A050.toInt(), bg, 0.25f)
                val deg = Colors.blend(0xFF8C6A3C.toInt(), bg, if (dark) 0.45f else 0.55f)
                val semi = Colors.blend(0xFF8C6A3C.toInt(), bg, 0.8f)
                GraphColors(Colors.ensure(0xFFE8A000.toInt(), Colors.AA_UI, bg), semi, 0xFF8D2C1E.toInt(),
                    intArrayOf(tonic, deg, deg, deg, deg, deg, deg, semi), chrom(tonic, deg, deg, semi))
            }
            else -> {
                // Follow the app colour: the base line takes its hue (dominants a paler tint), and
                // the trace the opposite hue, so the voice stands apart from the lines.
                val tonic = Colors.ensure(Colors.blend(accent, bg, 0.1f), Colors.AA_UI, bg)
                val dominant = Colors.blend(accent, bg, 0.55f)
                val natural = Colors.blend(base.onSurface, bg, if (dark) 0.86f else 0.84f)
                val semi = Colors.blend(base.onSurface, bg, if (dark) 0.93f else 0.92f)
                val scale = intArrayOf(tonic, natural, natural, natural, natural, natural, natural, semi)
                val trace = Colors.complement(accent, if (dark) 0.6f else 0.8f, if (dark) 1f else 0.85f) ?: base.defaultPitch
                GraphColors(Colors.ensure(trace, Colors.AA_UI, bg), base.defaultBeats, Colors.blend(accent, bg, 0.3f),
                    scale, chrom(tonic, dominant, natural, semi))
            }
        }
    }

    /** A rounded, pressable shape with a ripple in this palette. */
    fun chip(stroke: Int = chipStroke, fill: Int = chipFill, pressed: Int = chipPressed, radiusDp: Float = 10f, dp: Float): Drawable {
        val shape = GradientDrawable().apply {
            cornerRadius = radiusDp * dp
            setColor(fill)
            setStroke(dp.toInt().coerceAtLeast(1), stroke)
        }
        return RippleDrawable(ColorStateList.valueOf(pressed), shape, null)
    }

    /** A rounded rectangle fill. */
    fun rounded(fill: Int, radiusDp: Float, dp: Float, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radiusDp * dp
        setColor(fill)
        if (stroke != 0) setStroke(dp.toInt().coerceAtLeast(1), stroke)
    }

    /** Shape for clipping a ripple (only its outline is used, never its colour). */
    fun mask(radiusDp: Float, dp: Float): GradientDrawable = rounded(0xFF000000.toInt(), radiusDp, dp)

    /** Ripple for borderless touch targets. */
    fun ripple(mask: Drawable? = null): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(Colors.alpha(onSurface, 0.14f)), null, mask)

    companion object {
        const val GRAPH_APP = "app"
        const val GRAPH_CLASSIC = "classic"
        const val GRAPH_CONTRAST = "contrast"
        const val GRAPH_WARM = "warm"
        val GRAPH_SCHEMES = listOf(GRAPH_APP, GRAPH_CLASSIC, GRAPH_CONTRAST, GRAPH_WARM)

        const val SYSTEM = "system"
        const val DARK = "dark"
        const val BLACK = "black"
        const val LIGHT = "light"
        const val PARCHMENT = "parchment"
        val THEMES = listOf(SYSTEM, DARK, BLACK, LIGHT, PARCHMENT)

        fun blend(a: Int, b: Int, t: Float) = Colors.blend(a, b, t)

        private fun c(v: Long) = v.toInt()

        /** The palette for [theme] and [accent]; [SYSTEM] follows [night]. */
        fun of(theme: String, accent: Int, night: Boolean): Palette {
            val t = if (theme == SYSTEM) (if (night) DARK else LIGHT) else theme
            return Palette(BASES[t] ?: BASES.getValue(DARK), accent)
        }

        fun of(context: Context, theme: String, accent: Int): Palette {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            return of(theme, accent, night)
        }

        private fun chromatic(c: Int, natural: Int, sharp: Int) =
            IntArray(12) { pc -> if (pc == 0) c else if (pc in intArrayOf(2, 4, 5, 7, 9, 11)) natural else sharp }

        /** Tonic, 2nd..7th degree, semitone. */
        private fun scale(tonic: Long, degree: Long, semitone: Long) =
            intArrayOf(c(tonic), c(degree), c(degree), c(degree), c(degree), c(degree), c(degree), c(semitone))
        val MIDNIGHT_SCALE = scale(0xFF5C7BB8, 0xFF242D44, 0xFF161E31)
        val MIDNIGHT_CHROMATIC = chromatic(c(0xFF5C7BB8), c(0xFF242D44), c(0xFF161E31))
        val DARK_SCALE = scale(0xFF808080, 0xFF404040, 0xFF202020)
        val DARK_CHROMATIC = chromatic(c(0xFF808080), c(0xFF404040), c(0xFF282828))
        val LIGHT_SCALE = scale(0xFF7D8DA6, 0xFFD3DBE6, 0xFFE7ECF3)
        val LIGHT_CHROMATIC = chromatic(c(0xFF7D8DA6), c(0xFFD3DBE6), c(0xFFE7ECF3))
        val PARCHMENT_SCALE = scale(0xFF8C7A55, 0xFFD2C3A0, 0xFFE8DDC2)
        val PARCHMENT_CHROMATIC = chromatic(c(0xFF8C7A55), c(0xFFD2C3A0), c(0xFFE4D8BA))

        val BASES = mapOf(
            // Midnight: deep navy with a warm gold trace.
            DARK to Base(
                dark = true, surface = c(0xFF0A1020), surfaceContainer = c(0xFF121B31), surfaceContainerHigh = c(0xFF18223B), raised = c(0xFF101830),
                onSurface = c(0xFFEEF2FB), onSurfaceVariant = c(0xFFAEB5C6),
                graphBg = c(0xFF0A1020), bar = c(0xFF0A1020), chipFill = c(0xFF171D2D), infoFill = c(0xFF0F1628),
                label = c(0xFF8A93A8), labelStrong = c(0xFFD6DEEE),
                defaultPitch = c(0xFFFFD166), defaultBeats = c(0xFF1F2840), defaultMetronome = c(0xFF1C3A78),
                defaultScale = MIDNIGHT_SCALE, defaultChromatic = MIDNIGHT_CHROMATIC,
            ),
            BLACK to Base(
                dark = true, surface = c(0xFF000000), surfaceContainer = c(0xFF111111), surfaceContainerHigh = c(0xFF1A1A1A), raised = c(0xFF0D0D0D),
                onSurface = c(0xFFEEEEEE), onSurfaceVariant = c(0xFFB0B0B0),
                graphBg = c(0xFF000000), bar = c(0xFF000000), chipFill = c(0xFF121212), infoFill = c(0xFF0A0A0A),
                label = c(0xFF8A8A8A), labelStrong = c(0xFFE0E0E0),
                defaultPitch = c(0xFFFFFF00), defaultBeats = c(0xFF333333), defaultMetronome = c(0xFF000080),
                defaultScale = DARK_SCALE, defaultChromatic = DARK_CHROMATIC,
            ),
            // Light: cool white with deep navy text.
            LIGHT to Base(
                dark = false, surface = c(0xFFF5F8FC), surfaceContainer = c(0xFFFFFFFF), surfaceContainerHigh = c(0xFFFFFFFF), raised = c(0xFFFFFFFF),
                onSurface = c(0xFF02182B), onSurfaceVariant = c(0xFF4A5869),
                graphBg = c(0xFFF5F8FC), bar = c(0xFFF5F8FC), chipFill = c(0xFFE9EEF4), infoFill = c(0xFFE6ECF3),
                label = c(0xFF5A6675), labelStrong = c(0xFF02182B),
                defaultPitch = c(0xFFD8432A), defaultBeats = c(0xFFD3DBE5), defaultMetronome = c(0xFF9CC3F0),
                defaultScale = LIGHT_SCALE, defaultChromatic = LIGHT_CHROMATIC,
            ),
            PARCHMENT to Base(
                dark = false, surface = c(0xFFF6EEDC), surfaceContainer = c(0xFFFCF8EE), surfaceContainerHigh = c(0xFFFFFBF3), raised = c(0xFFFFFBF3),
                onSurface = c(0xFF2B1F0E), onSurfaceVariant = c(0xFF5E4E36),
                graphBg = c(0xFFFBF6EA), bar = c(0xFFF6EEDC), chipFill = c(0xFFEFE5CF), infoFill = c(0xFFE7DABD),
                label = c(0xFF6E5E44), labelStrong = c(0xFF2B1F0E),
                defaultPitch = c(0xFFB71C1C), defaultBeats = c(0xFFCDBE9C), defaultMetronome = c(0xFFE8C77A),
                defaultScale = PARCHMENT_SCALE, defaultChromatic = PARCHMENT_CHROMATIC,
            ),
        )
    }
}

/** Colours of the pitch graph: trace, beats, metronome, scale degrees (tonic..7th, semitone), chromatic C..B. */
class GraphColors(val pitch: Int, val beats: Int, val metronome: Int, val scale: IntArray, val chromatic: IntArray)

/** App language (English by default, or Greek), independent of the phone's language. */
object Lang {
    const val EN = "en"
    const val EL = "el"

    fun of(context: Context): String =
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).getString("language", EN) ?: EN

    fun wrap(base: Context): Context {
        val locale = Locale.forLanguageTag(of(base))
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}

/** Base of every screen: applies the language, the light/dark look and the system bar colours. */
abstract class ThemedActivity : AppCompatActivity() {
    protected lateinit var prefs: Prefs
    lateinit var palette: Palette
        protected set
    private var styleKey = ""

    /** Colour of the status and navigation bars. */
    protected open val systemBarColor: Int get() = palette.surface

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Lang.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        palette = prefs.palette()
        setTheme(if (palette.dark) R.style.Theme_Byz else R.style.Theme_Byz_Light)
        styleKey = currentStyleKey()
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(palette.surface)
        window.statusBarColor = systemBarColor
        window.navigationBarColor = systemBarColor
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !palette.dark
            isAppearanceLightNavigationBars = !palette.dark
        }
    }

    override fun onResume() {
        super.onResume()
        // Language, theme or app colour changed elsewhere: rebuild this screen.
        if (currentStyleKey() != styleKey) recreate()
    }

    private fun currentStyleKey() = Lang.of(this) + "|" + prefs.theme + "|" + prefs.accent + "|" +
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)

    /** Builds a dialog in this palette (background, title, text and buttons). */
    fun dialog(): AlertDialog.Builder =
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setBackground(palette.rounded(palette.surfaceContainerHigh, 28f, resources.displayMetrics.density, stroke = palette.line))

    /** Colours a shown dialog's buttons and text with the palette. */
    fun style(d: AlertDialog): AlertDialog {
        for (which in intArrayOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
            d.getButton(which)?.apply {
                setTextColor(palette.primaryText)
                typeface = Fonts.ui(this@ThemedActivity, Fonts.BOLD)
                isAllCaps = false
            }
        }
        d.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(palette.onSurfaceVariant)
        // Dialog titles in GFS Didot, like the page titles.
        d.findViewById<android.widget.TextView>(androidx.appcompat.R.id.alertTitle)?.apply {
            setTextColor(palette.onSurface)
            typeface = Fonts.display(this@ThemedActivity)
            textSize = 24f
        }
        d.listView?.let { tintTree(it) }
        return d
    }

    /** Tints plain widgets (edit fields, progress bars, radio buttons) inside [v] with the palette. */
    fun tintTree(v: View) {
        val p = palette
        val checkable = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(p.primary, p.outline))
        when (v) {
            is android.widget.EditText -> {
                v.setTextColor(p.onSurface)
                v.setHintTextColor(p.onSurfaceVariant)
                v.backgroundTintList = ColorStateList.valueOf(p.primary)
                v.highlightColor = Colors.alpha(p.primary, 0.35f)
                if (Build.VERSION.SDK_INT >= 29) v.textCursorDrawable?.setTint(p.primary)
            }
            is android.widget.CompoundButton -> { v.buttonTintList = checkable; v.setTextColor(p.onSurface) }
            is android.widget.ProgressBar -> {
                v.progressTintList = ColorStateList.valueOf(p.primary)
                v.progressBackgroundTintList = ColorStateList.valueOf(p.outlineVariant)
            }
            is android.widget.TextView -> if (v.currentTextColor == 0xFF000000.toInt() || v.currentTextColor == 0xFFFFFFFF.toInt()) v.setTextColor(p.onSurface)
        }
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) tintTree(v.getChildAt(i))
    }
}
