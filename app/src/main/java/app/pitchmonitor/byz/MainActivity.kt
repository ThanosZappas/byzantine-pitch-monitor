package app.pitchmonitor.byz

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale
import kotlin.math.pow

class MainActivity : ThemedActivity() {
    override val systemBarColor: Int get() = palette.bar
    private lateinit var store: RecordingStore
    private val liveTrack = PitchTrack()
    private val engine = AudioEngine(liveTrack)

    private lateinit var graph: PitchView
    private lateinit var tuner: TunerView
    private lateinit var titleView: TextView
    private lateinit var overline: TextView
    private lateinit var btnHold: TextView
    private lateinit var btnLive: TextView
    private lateinit var bottomStack: LinearLayout
    private lateinit var dock: LinearLayout
    private lateinit var baseDetails: TextView
    private lateinit var btnReset: com.google.android.material.button.MaterialButton
    private lateinit var btnVoice: com.google.android.material.button.MaterialButton
    private lateinit var transport: View
    private lateinit var btnStop: ImageButton
    private lateinit var btnRecord: ImageButton
    private lateinit var btnPlay: ImageButton
    private var edge: View? = null
    private val dpx by lazy { resources.displayMetrics.density }
    private fun px(v: Float) = (v * dpx).toInt()

    /** The recording last made, loaded or imported (for Play and Send). */
    private var current: File? = null
    private var currentAudio: Audio? = null
    private var player: Player? = null
    private var showingRecording = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startInput() else toast(getString(R.string.mic_needed))
    }

    /** Results from Settings / Appearance / Recordings: open a recording or import one. */
    private val hubResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data ?: return@registerForActivityResult
        data.getStringExtra(HubActivity.EXTRA_FILE)?.let { loadRecording(File(it)) }
        if (data.getStringExtra(HubActivity.EXTRA_ACTION) == HubActivity.ACTION_IMPORT) importAudio.launch(arrayOf("audio/*"))
    }

    private val importAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importFrom(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RecordingStore(this)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        graph = findViewById(R.id.graph)
        tuner = findViewById(R.id.tuner)
        tuner.source = graph
        tuner.silentText = getString(R.string.tuner_silent)
        titleView = findViewById(R.id.title)
        overline = findViewById(R.id.overline)
        btnHold = findViewById(R.id.btnHold)
        btnLive = findViewById(R.id.btnLive)
        btnLive.setOnClickListener { player?.stop(); showLive() }
        bottomStack = findViewById(R.id.bottomStack)
        dock = findViewById(R.id.dock)
        baseDetails = findViewById(R.id.baseDetails)
        btnReset = findViewById(R.id.btnBaseReset)
        btnVoice = findViewById(R.id.btnBaseVoice)
        transport = findViewById(R.id.transport)
        btnStop = findViewById(R.id.btnStop)
        btnRecord = findViewById(R.id.btnRecord)
        btnPlay = findViewById(R.id.btnPlay)

        titleView.typeface = Fonts.display(this)
        overline.typeface = Fonts.ui(this, Fonts.BOLD)
        applyPalette()
        baseDetails.setOnClickListener { setOffset(0) }
        graph.track = liveTrack
        graph.onZoom = { h, v -> prefs.hZoom = h; prefs.vZoom = v }
        graph.centerCents = Byzantine.niCents(prefs.niOffset, prefs.a4) + 600

        findViewById<View>(R.id.btnMenu).setOnClickListener { openMenu() }
        findViewById<View>(R.id.titleBox).apply {
            setOnClickListener { pickScale() }
            contentDescription = getString(R.string.choose_scale)
        }
        findViewById<com.google.android.material.navigationrail.NavigationRailView>(R.id.mainRail).apply {
            inflateMenu(R.menu.nav)
            labelVisibilityMode = com.google.android.material.navigationrail.NavigationRailView.LABEL_VISIBILITY_LABELED
            menuGravity = android.view.Gravity.CENTER
            setOnItemSelectedListener { openHub(pageOf(it.itemId)); false }
        }
        applyNavMode()
        setupSwipeToMenu()
        findViewById<View>(R.id.btnDown1).setOnClickListener { setOffset(prefs.niOffset - 1) }
        findViewById<View>(R.id.btnDown6).setOnClickListener { setOffset(prefs.niOffset - 6) }
        findViewById<View>(R.id.btnUp1).setOnClickListener { setOffset(prefs.niOffset + 1) }
        findViewById<View>(R.id.btnUp6).setOnClickListener { setOffset(prefs.niOffset + 6) }
        btnReset.setOnClickListener { setOffset(0) }
        btnVoice.setOnClickListener { baseFromVoice() }
        btnHold.setOnClickListener { toggleHold() }
        btnRecord.setOnClickListener { record() }
        btnStop.setOnClickListener { stopAll() }
        btnPlay.setOnClickListener { play() }
        // Keep the graph's centre, the edge swipe and the dock's width in step with the layout.
        findViewById<View>(R.id.graphBox).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutOverlays() }
        bottomStack.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutOverlays() }
        findViewById<View>(R.id.titleBox).addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol) fitTitle() }
        debugExtras()
    }

    /**
     * Debug builds only: lets screens be checked over adb on phones that block simulated taps.
     * `--es scale "Ήχος Α'"` or `--ei scaleIndex 1`, `--ez demo true` (a synthetic voice instead of the microphone),
     * `--es open settings|recordings`.
     */
    private var demo = false

    private var languageDialogShown = false

    /** First start only: English or Greek, then the app continues in that language. */
    private fun askLanguage() {
        if (languageDialogShown) return
        languageDialogShown = true
        val p = palette
        val kit = Kit(this, p)
        val d = resources.displayMetrics.density
        fun px(v: Float) = (v * d).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16f), px(4f), px(16f), px(8f)) }
        lateinit var dlg: androidx.appcompat.app.AlertDialog
        for ((code, title, sub) in listOf(Triple(Lang.EN, "English", "Continue in English"), Triple(Lang.EL, "Ελληνικά", "Συνέχεια στα ελληνικά"))) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(18f), px(14f), px(18f), px(14f))
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Colors.alpha(p.onSurface, 0.12f)),
                    p.rounded(p.surfaceContainer, 18f, d, stroke = p.line), null)
                addView(kit.titleText(title).apply { textSize = 18f })
                addView(kit.bodyText(sub))
                setOnClickListener {
                    prefs.language = code
                    dlg.dismiss()
                    if (code != Lang.EN) recreate() else onResume()
                }
            }
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(10f) })
        }
        dlg = dialog().setTitle("Language · Γλώσσα").setView(box).setCancelable(false).show()
        style(dlg)
    }

    private fun debugExtras() {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        // `--es theme light|dark|black|parchment|system`, `--es lang en|el`, `--ei accent 0..6`
        var restyle = false
        intent.getStringExtra("theme")?.let { if (it in Palette.THEMES && it != prefs.theme) { prefs.theme = it; restyle = true } }
        intent.getStringExtra("lang")?.let { if (it != prefs.language) { prefs.language = it; restyle = true } }
        intent.getIntExtra("accent", -1).takeIf { it in Prefs.ACCENTS.indices }?.let {
            if (Prefs.ACCENTS[it] != prefs.accent) { prefs.accent = Prefs.ACCENTS[it]; restyle = true }
        }
        intent.removeExtra("theme"); intent.removeExtra("lang"); intent.removeExtra("accent")
        if (restyle) { recreate(); return }
        intent.getStringExtra("scale")?.let { if (Catalog.ORDERED.contains(it)) prefs.scale = it }
        intent.getIntExtra("scaleIndex", -1).takeIf { it in Catalog.ORDERED.indices }?.let { prefs.scale = Catalog.ORDERED[it] }
        demo = intent.getBooleanExtra("demo", false)
        if (demo) Thread({ demoVoice() }, "demo-voice").start()
        intent.getStringExtra("importFile")?.let { importFrom(Uri.fromFile(File(it))) }
        when (intent.getStringExtra("open")) {
            "settings" -> openHub(HubActivity.PAGE_SETTINGS)
            "appearance" -> openHub(HubActivity.PAGE_APPEARANCE)
            "recordings" -> openHub(HubActivity.PAGE_RECORDINGS)
            "menu" -> openMenu()
            "scales" -> graph.post { pickScale() }
        }
    }

    /** A voice holding Pa with vibrato, sliding through Vou and Ga, with short breaths. */
    private fun demoVoice() {
        val pa = Byzantine.niCents(prefs.niOffset, prefs.a4) + 12 * Pitch.CENTS_PER_MORIO
        val notes = doubleArrayOf(0.0, 0.0, 167.0, 300.0, 167.0, 0.0, -200.0, 0.0)
        var t = 0
        while (!isDestroyed) {
            val i = (t / 140) % notes.size
            val inNote = t % 140
            val v = if (inNote > 128) Float.NaN
            else (pa + notes[i] - 40 + 18 * kotlin.math.sin(t / 6.0)).toFloat()
            liveTrack.add(v)
            t++
            Thread.sleep(11)
        }
    }

    override fun onResume() {
        super.onResume()
        applySettings()
        // First start: choose the language before anything else (the microphone request waits).
        if (!prefs.languageChosen) { askLanguage(); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startInput()
        } else {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onPause() {
        super.onPause()
        player?.stop()
        finishRecording()
        engine.stop()
    }

    private fun startInput() {
        if (player == null && !demo) engine.start()
    }

    // --- settings -----------------------------------------------------------------------

    private fun applySettings() {
        if (!Catalog.visible(prefs.scale, prefs.european)) {
            prefs.scale = Catalog.visibleList(prefs.european).first()
        }
        engine.thresholdRms = thresholdRms(prefs.threshold)
        graph.grid = prefs.buildGrid()
        graph.hZoom = prefs.hZoom
        graph.vZoom = prefs.vZoom
        graph.style = GraphStyle(
            // Picked colours keep their hue but are darkened/lightened until visible (3:1) on this theme's graph.
            pitchColor = Colors.ensure(prefs.colorPitch, Colors.AA_UI, palette.graphBg),
            beatsColor = Colors.ensure(prefs.colorBeats, 1.5, palette.graphBg), metronomeColor = prefs.colorMetronome,
            beatLines = prefs.beatLines, blink = prefs.blink, bpm = prefs.bpm, meter = prefs.meter,
            showTuner = prefs.showTuner, showHz = prefs.showHz, smoothing = prefs.smoothing,
            autoScroll = prefs.autoScroll, scrollSpeed = prefs.scrollSpeed,
        )
        tuner.visibility = if (prefs.showTuner) View.VISIBLE else View.GONE
        tuner.showHz = prefs.showHz
        tuner.a4 = prefs.a4
        tuner.byzantine = Byzantine.mode(prefs.scale) != null
        refreshHeader()
        btnHold.visibility = if (prefs.showHold) View.VISIBLE else View.GONE
        transport.visibility = if (prefs.hideTransport) View.GONE else View.VISIBLE
        refreshBase()
        refreshTransport()
    }

    /** Overline (genre · genus) and the mode's name in large letters. */
    private fun refreshHeader() {
        val mode = Byzantine.mode(prefs.scale)
        val parts = ArrayList<String>(2)
        if (mode != null) {
            mode.genreFor(prefs.genre)?.let { parts += genreName(it) }
            parts += genusName(mode.genus)
        } else {
            parts += getString(R.string.european_one)
            parts += "12-TET"
        }
        overline.text = caps(parts.joinToString(" · "))
        titleView.text = Catalog.displayName(prefs.scale, english)
        titleView.post { fitTitle() }
    }

    /** Greek capitals drop the accent (ΕΙΡΜΟΛΟΓΙΚΟ, not ΕΙΡΜΟΛΟΓΙΚΌ); the diaeresis stays (ΕΥΡΩΠΑΪΚΗ). */
    private fun caps(s: String): String {
        val bare = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace("\u0301", "")
        return java.text.Normalizer.normalize(bare.uppercase(Locale.ROOT), java.text.Normalizer.Form.NFC)
    }

    /** Long mode names (Πλ.Δ' εκ του Γα) shrink until they fit beside the menu button. */
    private fun fitTitle() {
        val box = findViewById<View>(R.id.titleBox)
        val avail = box.width - box.paddingLeft - box.paddingRight - px(30f)
        if (avail <= 0) return
        val max = if (compact) 26f else 33f
        val paint = android.graphics.Paint(titleView.paint)
        val text = titleView.text.toString()
        var size = max
        val sp = resources.displayMetrics.scaledDensity
        paint.textSize = size * sp
        while (size > 18f && paint.measureText(text) > avail) { size -= 1f; paint.textSize = size * sp }
        if (titleView.textSize != size * sp) titleView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size)
    }

    private fun genusName(g: Genus, short: Boolean = false) = getString(when (g) {
        Genus.SOFT_CHROMATIC_NI -> if (short) R.string.genus_soft_short else R.string.genus_soft_chromatic
        Genus.HARD_CHROMATIC_PA -> if (short) R.string.genus_hard_short else R.string.genus_hard_chromatic
        Genus.ENHARMONIC_GA -> R.string.genus_enharmonic
        else -> R.string.genus_diatonic
    })

    /**
     * Places the floating controls: the dock at most 520 dp wide, the graph's centre above it,
     * and the edge-swipe strip ending above the controls (so it never covers the +6 key).
     */
    private fun layoutOverlays() {
        val box = findViewById<View>(R.id.graphBox)
        val h = box.height
        if (h == 0) return
        // One-row dock on short screens needs more width than the two-row dock.
        val want = minOf(box.width - px(24f), px(if (compact) 720f else 520f))
        val lp = bottomStack.layoutParams
        if (lp.width != want) { lp.width = want; box.post { bottomStack.layoutParams = lp } }
        val dockTop = bottomStack.top + dock.top
        graph.insetBottom = if (dock.visibility == View.VISIBLE) (h - dockTop).toFloat() else 0f
        val firstTop = when {
            transport.visibility == View.VISIBLE -> bottomStack.top + transport.top
            dock.visibility == View.VISIBLE -> dockTop
            else -> h
        }
        edge?.let { e ->
            val elp = e.layoutParams as android.widget.FrameLayout.LayoutParams
            val bottom = (h - firstTop).coerceAtLeast(0)
            if (elp.bottomMargin != bottom) { elp.bottomMargin = bottom; box.post { e.layoutParams = elp } }
        }
    }

    /** Short screens (phones in landscape): the tuner moves into the header and the dock is one row. */
    private var compact = false

    private fun applyCompact() {
        val want = resources.configuration.screenHeightDp < 480
        if (want == compact && tuner.parent != null) return
        compact = want
        val column = findViewById<LinearLayout>(R.id.column)
        val topBar = findViewById<LinearLayout>(R.id.topBar)
        (tuner.parent as? ViewGroup)?.removeView(tuner)
        if (compact) {
            topBar.addView(tuner, topBar.indexOfChild(findViewById(R.id.btnMenu)), LinearLayout.LayoutParams(px(330f), px(64f)).apply { marginEnd = px(10f) })
        } else {
            column.addView(tuner, column.indexOfChild(topBar) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(80f)).apply {
                marginStart = px(14f); marginEnd = px(14f); bottomMargin = px(4f)
            })
        }
        val actions = findViewById<LinearLayout>(R.id.actionRow)
        dock.orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        findViewById<View>(R.id.stepRow).layoutParams = LinearLayout.LayoutParams(
            if (compact) 0 else ViewGroup.LayoutParams.MATCH_PARENT, px(44f), if (compact) 1f else 0f)
        actions.layoutParams = LinearLayout.LayoutParams(
            if (compact) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT, px(if (compact) 44f else 46f)).apply {
            if (compact) marginStart = px(8f) else topMargin = px(8f)
        }
        btnVoice.layoutParams = LinearLayout.LayoutParams(if (compact) ViewGroup.LayoutParams.WRAP_CONTENT else 0, ViewGroup.LayoutParams.MATCH_PARENT,
            if (compact) 0f else 1f).apply { marginStart = px(8f) }
        // Reset is icon-only in the one-row dock (its description still says what it does).
        btnReset.text = if (compact) "" else getString(R.string.reset)
        btnReset.iconPadding = if (compact) 0 else px(8f)
        btnReset.setPadding(px(if (compact) 13f else 14f), 0, px(if (compact) 13f else 16f), 0)
        layoutOverlays()
        titleView.post { fitTitle() }
    }

    /** Colours, fonts and shapes of every control, from the theme and app colour. */
    private fun applyPalette() {
        val p = palette
        val d = dpx
        fun ripple(content: android.graphics.drawable.Drawable?, mask: android.graphics.drawable.Drawable? = null) =
            android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Colors.alpha(p.onSurface, 0.12f)), content, mask)
        fun oval(fill: Int, stroke: Int) = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(fill); setStroke(d.toInt().coerceAtLeast(1), stroke)
        }
        findViewById<View>(R.id.root).setBackgroundColor(p.surface)
        overline.setTextColor(p.muted)
        titleView.setTextColor(p.onSurface)
        findViewById<ImageView>(R.id.titleChevron).imageTintList = android.content.res.ColorStateList.valueOf(p.muted)
        findViewById<View>(R.id.titleBox).background = ripple(null, p.mask(16f, d))
        findViewById<ImageButton>(R.id.btnMenu).apply {
            imageTintList = android.content.res.ColorStateList.valueOf(p.onSurface)
            background = ripple(oval(Colors.over(p.soft, p.surface), p.line))
        }
        findViewById<View>(R.id.railLine).setBackgroundColor(p.line)
        findViewById<com.google.android.material.navigationrail.NavigationRailView>(R.id.mainRail).apply {
            setBackgroundColor(p.surface)
            HubActivity.styleRail(this, p, checkable = false)
        }
        tuner.setPalette(p)
        graph.setPalette(p)

        // Dock: a raised card with a hairline and a soft shadow.
        dock.background = p.rounded(p.raised, 26f, d, stroke = p.line)
        dock.elevation = 10 * d
        dock.outlineSpotShadowColor = 0xFF000000.toInt()
        dock.outlineAmbientShadowColor = 0xFF000000.toInt()
        for (id in intArrayOf(R.id.btnDown1, R.id.btnDown6, R.id.btnUp6, R.id.btnUp1)) findViewById<TextView>(id).apply {
            background = ripple(p.rounded(Colors.over(p.soft, p.raised), 16f, d, stroke = p.line))
            setTextColor(p.accentOnSoft)
            typeface = Fonts.ui(this@MainActivity, Fonts.BOLD)
        }
        baseDetails.background = ripple(null, p.mask(16f, d))
        btnReset.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(Colors.over(p.soft, p.raised))
            strokeColor = android.content.res.ColorStateList.valueOf(p.line)
            strokeWidth = d.toInt().coerceAtLeast(1)
            cornerRadius = px(16f)
            setTextColor(p.onSurfaceVariant)
            iconTint = android.content.res.ColorStateList.valueOf(p.onSurfaceVariant)
            rippleColor = android.content.res.ColorStateList.valueOf(Colors.alpha(p.onSurface, 0.12f))
            typeface = Fonts.ui(this@MainActivity, Fonts.SEMIBOLD)
        }
        btnVoice.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(p.primary)
            cornerRadius = px(16f)
            setTextColor(p.onPrimary)
            iconTint = android.content.res.ColorStateList.valueOf(p.onPrimary)
            rippleColor = android.content.res.ColorStateList.valueOf(Colors.alpha(p.onPrimary, 0.18f))
            typeface = Fonts.ui(this@MainActivity, Fonts.BOLD)
        }

        // Recorder: a small floating pill.
        transport.background = p.rounded(p.raised, 99f, d, stroke = p.line)
        transport.elevation = 6 * d
        btnStop.imageTintList = android.content.res.ColorStateList.valueOf(p.stop)
        btnRecord.imageTintList = android.content.res.ColorStateList.valueOf(p.record)
        btnPlay.imageTintList = android.content.res.ColorStateList.valueOf(p.play)
        for (b in listOf(btnStop, btnRecord, btnPlay)) b.background = p.ripple(android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape()))

        btnLive.background = ripple(p.rounded(Colors.over(p.selBg, p.graphBg), 99f, d, stroke = p.selBorder))
        btnLive.setTextColor(p.selFg)
        btnLive.typeface = Fonts.ui(this, Fonts.SEMIBOLD)
        btnHold.typeface = Fonts.ui(this, Fonts.BOLD)
        applyCompact()
        refreshHold()
    }

    // --- navigation -------------------------------------------------------------------------

    private fun pageOf(itemId: Int) = when (itemId) {
        R.id.nav_appearance -> HubActivity.PAGE_APPEARANCE
        R.id.nav_recordings -> HubActivity.PAGE_RECORDINGS
        else -> HubActivity.PAGE_SETTINGS
    }

    /** Opens a destination with a slide-in from the right (the rail's side). */
    private fun openHub(page: String) {
        val i = Intent(this, HubActivity::class.java).putExtra(HubActivity.EXTRA_PAGE, page)
        for (k in listOf("scrollTo", "picker", "selectAll")) intent.extras?.get(k)?.let { v ->
            when (v) { is Int -> i.putExtra(k, v); is Boolean -> i.putExtra(k, v) }
        }
        hubResult.launch(i, androidx.core.app.ActivityOptionsCompat.makeCustomAnimation(this, R.anim.nav_enter, R.anim.nav_hold))
    }

    /**
     * Phones (< 600 dp wide): a menu button opens a side panel from the right.
     * Wide screens (landscape, tablets): a permanent navigation rail on the right instead.
     */
    private fun applyNavMode() {
        val wide = isWide()
        findViewById<View>(R.id.mainRail).visibility = if (wide) View.VISIBLE else View.GONE
        findViewById<View>(R.id.railLine).visibility = if (wide) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnMenu).visibility = if (wide) View.GONE else View.VISIBLE
    }

    /**
     * Swipe to open the navigation panel (phones): in from the right edge of the graph, or a
     * left swipe on the title bar. The middle of the right edge is excluded from the system Back
     * gesture so the swipe reaches the app.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeToMenu() {
        val d = resources.displayMetrics.density
        val edge = View(this).apply { contentDescription = getString(R.string.menu) }
        this.edge = edge
        (graph.parent as android.widget.FrameLayout).addView(edge,
            android.widget.FrameLayout.LayoutParams((20 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.END))
        edge.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
            val band = (200 * d).toInt().coerceAtMost(bottom - top)
            val y0 = (bottom - top - band) / 2
            v.systemGestureExclusionRects = listOf(android.graphics.Rect(0, y0, v.width, y0 + band))
        }
        var downX = 0f
        var fired = false
        edge.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downX = e.rawX; fired = false; true }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!fired && downX - e.rawX > 32 * d && !isWide()) { fired = true; openMenu() }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> { if (!fired) v.performClick(); true }
                else -> true
            }
        }
        val fling = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 != null && e1.x - e2.x > 48 * d && kotlin.math.abs(vx) > kotlin.math.abs(vy) && !isWide()) { openMenu(); return true }
                return false
            }
        })
        findViewById<View>(R.id.topBar).setOnTouchListener { v, e -> fling.onTouchEvent(e); if (e.action == android.view.MotionEvent.ACTION_UP) v.performClick(); true }
        // A left swipe that starts on the mode's name opens the menu too (a tap still opens the scales).
        var flung = false
        val titleFling = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent): Boolean { flung = false; return false }
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 != null && e1.x - e2.x > 48 * d && kotlin.math.abs(vx) > kotlin.math.abs(vy) && !isWide()) { flung = true; openMenu() }
                return flung
            }
        })
        findViewById<View>(R.id.titleBox).setOnTouchListener { v, e ->
            titleFling.onTouchEvent(e)
            if (flung && e.actionMasked == android.view.MotionEvent.ACTION_UP) { v.isPressed = false; true } else false
        }
    }

    private fun isWide() = resources.configuration.screenWidthDp >= 600

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyNavMode()
        applyCompact()
    }

    /** The side panel: the three destinations, then name, version and email pinned at the bottom. */
    private fun openMenu() {
        val p = palette
        val d = dpx
        val sheet = com.google.android.material.sidesheet.SideSheetDialog(this)
        val kit = Kit(this, p)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14f), px(28f), px(14f), px(14f))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(p.raised)
                setStroke(d.toInt().coerceAtLeast(1), p.line)
                val r = 28 * d
                cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            }
        }
        content.addView(kit.overline(getString(R.string.menu)).apply { setPadding(px(10f), 0, px(10f), px(4f)) })
        content.addView(TextView(this).apply {
            setText(R.string.app_name)
            typeface = Fonts.display(this@MainActivity)
            textSize = 26f
            setTextColor(p.onSurface)
            setPadding(px(10f), 0, px(10f), px(20f))
        })
        val items = listOf(
            Triple(R.drawable.ic_settings_tune, R.string.settings, R.string.nav_settings_desc) to HubActivity.PAGE_SETTINGS,
            Triple(R.drawable.ic_palette, R.string.appearance, R.string.nav_appearance_desc) to HubActivity.PAGE_APPEARANCE,
            Triple(R.drawable.ic_library_music, R.string.recordings, R.string.nav_recordings_desc) to HubActivity.PAGE_RECORDINGS,
        )
        for ((t, page) in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(px(10f), px(10f), px(12f), px(10f))
                background = p.ripple(p.mask(18f, d))
                minimumHeight = px(60f)
                setOnClickListener { sheet.dismiss(); openHub(page) }
            }
            row.addView(android.widget.FrameLayout(this).apply {
                background = p.rounded(Colors.over(p.soft, p.raised), 14f, d, stroke = p.line)
                addView(kit.icon(t.first, p.onSurface), android.widget.FrameLayout.LayoutParams(px(20f), px(20f), android.view.Gravity.CENTER))
            }, LinearLayout.LayoutParams(px(42f), px(42f)).apply { marginEnd = px(14f) })
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(kit.titleText(getString(t.second)).apply { textSize = 15f })
            texts.addView(kit.bodyText(getString(t.third)))
            row.addView(texts)
            content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(2f) })
        }
        content.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(View(this).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            setMargins(px(10f), 0, px(10f), px(6f))
        })
        val version = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(px(10f), 0, 0, 0)
            addView(TextView(this@MainActivity).apply {
                text = "v$version · ${HubActivity.DEVELOPER}"
                textSize = 11.5f
                setTextColor(p.muted)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(px(10f), px(10f), px(10f), px(10f))
                background = p.ripple(p.mask(16f, d))
                contentDescription = getString(R.string.feedback)
                addView(kit.icon(R.drawable.ic_mail, p.primaryText), LinearLayout.LayoutParams(px(16f), px(16f)).apply { marginEnd = px(6f) })
                addView(TextView(this@MainActivity).apply {
                    setText(R.string.email_short); textSize = 12.5f; setTextColor(p.primaryText); typeface = Fonts.ui(this@MainActivity, Fonts.SEMIBOLD)
                })
                setOnClickListener { HubActivity.sendFeedback(this@MainActivity, version) }
            })
        })
        // Scrolls on short screens; on tall ones the footer stays at the bottom.
        val scroller = android.widget.ScrollView(this).apply {
            isFillViewport = true
            background = content.background
            content.background = null
            addView(content)
        }
        sheet.setContentView(scroller)
        sheet.show()
        // Let our rounded panel show instead of the sheet's default square background.
        (scroller.parent as? View)?.background = null
    }

    private fun genreName(g: Genre) = getString(when (g) {
        Genre.HEIRMOLOGIC -> R.string.genre_heirmologic
        Genre.PAPADIC -> R.string.genre_papadic
        else -> R.string.genre_sticheraric
    })

    private val english get() = prefs.language == Lang.EN

    /**
     * The scale picker, a bottom sheet: three genre tabs (Ειρμολογικό / Στιχηραρικό / Παπαδικό),
     * the Byzantine modes, then the European scales. A tab only changes the list; tapping a scale
     * applies it with that tab's genre. The tick marks the scale in use only on its own genre's
     * tab (modes without genre forms are the same on every tab).
     */
    private fun pickScale() {
        val p = palette
        val kit = Kit(this, p)
        val d = dpx
        val names = Catalog.visibleList(prefs.european)
        val byzantine = names.filter { Catalog.isByzantine(it) }
        val european = names.filter { !Catalog.isByzantine(it) }
        val genres = Genre.entries
        val currentGenre = Byzantine.mode(prefs.scale)?.genreFor(prefs.genre)
        var tab = currentGenre ?: prefs.genre
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(14f), px(10f), px(14f), px(20f)) }
        content.addView(View(this).apply { background = p.rounded(Colors.alpha(p.muted, 0.5f), 2f, d) },
            LinearLayout.LayoutParams(px(40f), px(4f)).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; bottomMargin = px(12f) })
        content.addView(TextView(this).apply {
            setText(R.string.scale)
            typeface = Fonts.display(this@MainActivity)
            textSize = 29f
            setTextColor(p.onSurface)
            setPadding(px(6f), 0, px(6f), px(12f))
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun row(name: String, right: String, current: Boolean, onClick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(px(12f), px(7f), px(14f), px(7f))
            minimumHeight = px(38f)
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Colors.alpha(p.onSurface, 0.12f)),
                if (current) p.rounded(Colors.over(p.selBg, p.raised), 16f, d, stroke = p.selBorder) else null, p.mask(16f, d))
            contentDescription = "$name, $right" + if (current) " ✓" else ""
            isSelected = current
            addView(kit.icon(R.drawable.ic_check, p.accentOnSoft).apply { visibility = if (current) View.VISIBLE else View.INVISIBLE },
                LinearLayout.LayoutParams(px(18f), px(18f)).apply { marginEnd = px(12f) })
            addView(TextView(this@MainActivity).apply {
                text = name
                textSize = 15f
                typeface = Fonts.ui(this@MainActivity, Fonts.SEMIBOLD)
                setTextColor(if (current) p.selFg else p.onSurface)
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@MainActivity).apply {
                text = right
                textSize = 11f
                letterSpacing = 0.02f
                typeface = Fonts.ui(this@MainActivity, Fonts.SEMIBOLD)
                setTextColor(p.muted)
                setPadding(px(8f), 0, 0, 0)
            })
            setOnClickListener { onClick() }
        }

        fun group(title: Int) = list.addView(kit.overline(getString(title)).apply { setPadding(px(12f), px(12f), px(12f), px(6f)) })

        fun fill() {
            list.removeAllViews()
            if (byzantine.isNotEmpty()) group(R.string.byzantine_modes)
            for (name in byzantine) {
                val mode = Byzantine.mode(name) ?: continue
                val hasGenres = mode.genres.isNotEmpty()
                val isCurrent = name == prefs.scale && (!hasGenres || currentGenre == tab)
                list.addView(row(Catalog.displayName(name, english), genusName(mode.genus, short = true), isCurrent) {
                    prefs.scale = name
                    if (hasGenres) prefs.genreName = tab.name
                    applySettings()
                    sheet.dismiss()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(2f) })
            }
            if (european.isNotEmpty()) group(R.string.european_group)
            for (name in european) {
                list.addView(row(name, "12-TET", name == prefs.scale) {
                    prefs.scale = name
                    applySettings()
                    sheet.dismiss()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(2f) })
            }
        }

        if (byzantine.isNotEmpty()) content.addView(kit.pillTabs(genres.map { genreName(it) }, genres.indexOf(tab)) { i ->
            tab = genres[i]
            fill()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(4f) })
        fill()
        content.addView(list)
        val scroll = androidx.core.widget.NestedScrollView(this).apply {
            addView(content)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(p.raised)
                setStroke(d.toInt().coerceAtLeast(1), p.line)
                val r = 30 * d
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        sheet.setContentView(scroll)
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.show()
        (scroll.parent as? View)?.background = null
        // The navigation bar continues the sheet's colour.
        sheet.window?.let { w ->
            @Suppress("DEPRECATION")
            w.navigationBarColor = p.raised
            androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars = !p.dark
        }
    }

    // --- base (Ni) ------------------------------------------------------------------------

    private fun setOffset(moria: Int) {
        prefs.niOffset = moria.coerceIn(-72, 72)
        graph.grid = prefs.buildGrid()
        refreshBase()
    }

    private fun refreshBase() {
        val byz = Byzantine.mode(prefs.scale) != null
        dock.visibility = if (byz) View.VISIBLE else View.GONE
        val o = prefs.niOffset
        val hz = Byzantine.NI_NATURAL_HZ * 2.0.pow(o / 72.0)
        val top = String.format(Locale.US, "ΝΗ %+dμ", o)
        val bottom = String.format(Locale.US, "%.1f Hz", hz)
        val p = palette
        baseDetails.text = android.text.SpannableStringBuilder().apply {
            append(top, android.text.style.TypefaceSpan(Fonts.ui(this@MainActivity, Fonts.BOLD)), 0)
            setSpan(android.text.style.ForegroundColorSpan(p.onSurface), 0, length, 0)
            append("\n")
            val start = length
            append(bottom)
            setSpan(android.text.style.AbsoluteSizeSpan(11, true), start, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(p.muted), start, length, 0)
            setSpan(android.text.style.TypefaceSpan(Fonts.ui(this@MainActivity, Fonts.MEDIUM)), start, length, 0)
        }
        btnReset.isEnabled = o != 0
        btnReset.alpha = if (o != 0) 1f else 0.45f
    }

    /** Moves Ni by whole moria so that the mode's base lands on the note being sung now. */
    private fun baseFromVoice() {
        val mode = Byzantine.mode(prefs.scale) ?: return
        val cents = liveTrack.lastVoicedCents
        if (cents.isNaN() || SystemClock.uptimeMillis() - liveTrack.lastVoicedAt > 1500) {
            toast(getString(R.string.sing_base))
            return
        }
        val base = mode.baseFor(prefs.genre)
        val shift = Byzantine.voiceShift(cents, mode.genus.positions[base], prefs.a4)
        setOffset(shift)
        toast(getString(R.string.base_set, Byzantine.NAMES[base], shift))
    }

    // --- hold -----------------------------------------------------------------------------

    private fun toggleHold() {
        if (showingRecording && player == null) {
            // Leave the recording and go back to the live voice.
            showLive()
            return
        }
        graph.held = !graph.held
        refreshHold()
    }

    private fun refreshHold() {
        val on = graph.held
        val p = palette
        btnHold.isActivated = on
        btnHold.background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Colors.alpha(p.onSurface, 0.12f)),
            if (on) p.rounded(Colors.over(p.selBg, p.graphBg), 99f, dpx, stroke = p.selBorder)
            else p.rounded(Colors.over(p.soft, p.graphBg), 99f, dpx, stroke = p.line), null)
        btnHold.setTextColor(if (on) p.selFg else p.hold)
    }

    private fun showLive() {
        showingRecording = false
        graph.track = liveTrack
        graph.playbackFrame = null
        graph.held = false
        refreshHold()
        refreshTransport()
    }

    // --- recordings -----------------------------------------------------------------------

    private fun refreshTransport() {
        btnLive.visibility = if (showingRecording) View.VISIBLE else View.GONE
        val recording = engine.recording
        val playing = player != null
        btnRecord.isEnabled = !playing
        btnRecord.alpha = if (playing) 0.35f else 1f
        btnRecord.isActivated = recording
        btnStop.isEnabled = recording || playing || showingRecording
        btnStop.alpha = if (btnStop.isEnabled) 1f else 0.35f
        val canPlay = !recording && !playing && current != null
        btnPlay.isEnabled = canPlay
        btnPlay.alpha = if (canPlay) 1f else 0.35f
    }

    private fun record() {
        if (engine.recording) {
            finishRecording()
            return
        }
        if (!engine.running) { toast(getString(R.string.mic_unavailable)); return }
        showLive()
        engine.startRecording(store.newFile())
        toast(getString(R.string.recording_started))
        refreshTransport()
    }

    private fun finishRecording() {
        val f = engine.stopRecording() ?: return
        current = f
        currentAudio = null
        refreshTransport()
    }

    private fun stopAll() {
        when {
            engine.recording -> { finishRecording(); toast(getString(R.string.saved, current?.nameWithoutExtension ?: "")) }
            player != null -> player?.stop()
            showingRecording -> showLive()
        }
        refreshTransport()
    }

    private fun play() {
        val f = current ?: return
        val audio = currentAudio
        if (audio == null || !showingRecording) {
            loadRecording(f, playAfter = true)
            return
        }
        startPlayback(audio)
    }

    private fun startPlayback(audio: Audio) {
        engine.stop()
        val p = Player(audio) { runOnUiThread { playbackEnded() } }
        player = p
        graph.held = true
        p.start()
        tickPlayback()
        refreshTransport()
    }

    private fun tickPlayback() {
        val p = player ?: return
        graph.playbackFrame = p.positionSeconds * FRAMES_PER_SECOND
        graph.postDelayed({ tickPlayback() }, 16)
    }

    private fun playbackEnded() {
        player = null
        graph.playbackFrame = null
        refreshHold()
        refreshTransport()
        startInput()
    }

    /**
     * Runs [work] on a background thread behind a progress dialog with Cancel. [work] gets a
     * progress callback (0..1, returns false once cancelled). Errors are shown in a dialog and
     * the graph goes back to the live voice.
     */
    private fun <T> withProgress(title: String, work: ((Float) -> Boolean) -> T, done: (T) -> Unit) {
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(bar) }
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val dialog = dialog()
            .setTitle(title)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelled.set(true) }
            .show()
        style(dialog); tintTree(box)
        Thread({
            val result = runCatching {
                work { f -> runOnUiThread { bar.progress = (f * 1000).toInt() }; !cancelled.get() }
            }
            runOnUiThread {
                if (!isFinishing) runCatching { dialog.dismiss() }
                result.onSuccess(done).onFailure { e ->
                    if (e !is CancelledException) {
                        showLive()
                        style(dialog().setTitle(R.string.app_name)
                            .setMessage(getString(R.string.error_open, e.message ?: e.javaClass.simpleName))
                            .setPositiveButton(android.R.string.ok, null).show())
                    }
                }
            }
        }, "load").start()
    }

    /** Analyses [file] and shows its pitch on the graph (held, at its end). */
    private fun loadRecording(file: File, playAfter: Boolean = false) {
        val threshold = thresholdRms(prefs.threshold)
        withProgress(getString(R.string.loading, file.nameWithoutExtension), { progress ->
            val audio = Audio.readWav(file)
            audio to analyseAudio(audio, threshold, progress)
        }) { (audio, frames) ->
            if (frames.none { !it.isNaN() }) {
                showLive()
                style(dialog().setMessage(R.string.no_pitch).setPositiveButton(android.R.string.ok, null).show())
                return@withProgress
            }
            current = file
            currentAudio = audio
            showingRecording = true
            graph.track = PitchTrack.of(frames)
            graph.playbackFrame = null
            graph.held = false
            graph.held = true
            // Centre on the end of the recording.
            for (i in frames.indices.reversed()) if (!frames[i].isNaN()) { graph.centerCents = frames[i].toDouble(); break }
            refreshHold()
            refreshTransport()
            if (playAfter) startPlayback(audio)
        }
    }

    private fun importFrom(uri: Uri) {
        val name = displayName(uri)?.substringBeforeLast('.') ?: "import"
        withProgress(getString(R.string.importing, name), { progress ->
            val audio = Audio.decode(this, uri, progress)
            val file = store.unique(name)
            WavWriter.writeAll(file, audio.sampleRate, audio.samples)
            file
        }) { loadRecording(it) }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

}
