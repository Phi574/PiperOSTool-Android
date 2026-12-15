package com.piperostool

import android.Manifest
import android.app.Dialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.Visualizer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import com.piperos.services.sdk.PiperServicesSdk
import com.piperos.services.sdk.audio.TurboSoundCatalog
import com.piperos.services.sdk.audio.TurboSoundTuning
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** Controls are applied by Services. The SDK supplies the driver catalog and tuning rules. */
class TurboSoundActivity : AppCompatActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Pair<String, Bundle>>()
    private var busy = false
    private var schemaReady = false
    private var noise: TurboPinkNoise? = null
    private var noiseBypassed = false
    private lateinit var noiseButton: TextView
    private lateinit var noiseSwitch: SwitchMaterial
    private val stopNoiseTask = Runnable { stopNoise() }
    private var rendering = false
    private var dragging = false
    private var state = Bundle()
    private val bands = IntArray(10)
    private val bandViews = mutableListOf<TurboBandView>()
    private val presetTiles = linkedMapOf<String, View>()
    private val deviceTiles = linkedMapOf<String, View>()
    private val engineTiles = linkedMapOf<String, View>()
    private val signatureTiles = linkedMapOf<String, View>()
    private val switches = linkedMapOf<String, SwitchMaterial>()
    private val sliders = linkedMapOf<String, SeekBar>()
    private val sliderLabels = linkedMapOf<String, TextView>()
    private lateinit var master: SwitchMaterial
    private lateinit var privileged: SwitchMaterial
    private lateinit var status: TextView
    private lateinit var deviceName: TextView
    private lateinit var deviceDetails: TextView
    private lateinit var warning: TextView
    private lateinit var curve: TurboCurveView
    private lateinit var spectrum: TurboSpectrumView
    private lateinit var spectrumHint: TextView
    private lateinit var spectrumFrame: View
    private lateinit var output: TextView
    private lateinit var diagnostics: TextView
    private lateinit var spatialMode: TextView
    private var capture: TurboSpectrumCapture? = null
    private var spectrumWanted = false
    private var fps = 60
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && spectrumWanted) startSpectrum() else { spectrumWanted = false; updateSpectrumHint() }
    }
    private val bandCommit = Runnable { sendBands() }
    private val poll = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                if (!busy && !dragging && queue.isEmpty()) request("status")
                handler.postDelayed(this, 5000)
            }
        }
    }

    private fun dp(v: Int) = PhoneAssistantUi.dp(this, v)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun gap(parent: LinearLayout, n: Int = 10) = PhoneAssistantUi.addGap(parent, this, n)
    private fun label(text: String, size: Float, bold: Boolean = false, secondary: Boolean = false) =
        TextView(this).apply {
            this.text = text; textSize = size
            setTextColor(if (secondary) PiperModernUi.secondaryTextColor(this@TurboSoundActivity) else PiperModernUi.textColor(this@TurboSoundActivity))
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    private fun card(parent: LinearLayout, title: String): LinearLayout {
        gap(parent, 14)
        val box = PhoneAssistantUi.card(this, 15)
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(View(this@TurboSoundActivity).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat(); setColor(PiperModernUi.accentColor(this@TurboSoundActivity))
                }
            }, LinearLayout.LayoutParams(dp(4), dp(21)).apply { marginEnd = dp(10) })
            addView(label(title, 15f, true), LinearLayout.LayoutParams(0, -2, 1f))
        }
        box.addView(header); gap(box, 13); parent.addView(box)
        return box
    }
    private fun tile(title: String, subtitle: String, glyph: String = "", click: () -> Unit): LinearLayout =
        column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(6), dp(4), dp(6))
            if (glyph.isNotEmpty()) addView(label(glyph, 22f).apply { gravity = Gravity.CENTER })
            addView(label(title, 14f, true).apply { gravity = Gravity.CENTER; maxLines = 2 })
            if (subtitle.isNotEmpty()) addView(label(subtitle, 11f, secondary = true).apply { gravity = Gravity.CENTER; maxLines = 1 })
            isClickable = true; isFocusable = true
            setOnClickListener { click() }
            styleTile(this, false, true)
        }
    private fun styleTile(view: View, selected: Boolean, available: Boolean) {
        val accent = PiperModernUi.accentColor(this)
        view.background = GradientDrawable().apply {
            cornerRadius = dp(15).toFloat()
            setColor(if (selected) Color.argb(if (PiperModernUi.isDark(this@TurboSoundActivity)) 60 else 28,
                Color.red(accent), Color.green(accent), Color.blue(accent)) else PiperModernUi.surfaceColor(this@TurboSoundActivity))
            setStroke(dp(if (selected) 2 else 1), if (selected) accent else PiperModernUi.borderColor(this@TurboSoundActivity))
        }
        view.isSelected = selected
        view.isEnabled = available
        view.alpha = if (available) 1f else .45f
    }
    private fun grid(parent: LinearLayout, entries: List<Pair<String, View>>, columns: Int, height: Int) {
        entries.chunked(columns).forEach { rowItems ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until columns) {
                val child = rowItems.getOrNull(i)?.second ?: View(this)
                row.addView(child, LinearLayout.LayoutParams(0, dp(height), 1f).apply {
                    if (i > 0) marginStart = dp(5)
                })
            }
            parent.addView(row); gap(parent, 6)
        }
    }
    private val presets = listOf(
        Triple("bass", R.string.turbo_ui_bass_name, "🔥"),
        Triple("bw", 0, "🔊"),
        Triple("hifi", 0, "💎"),
        Triple("vocal", R.string.turbo_ui_vocal_name, "🎤"),
        Triple("surround", 0, "🛰️"),
        Triple("game", R.string.turbo_ui_game_name, "🎮"),
        Triple("movie", R.string.turbo_ui_movie_name, "🎬"),
        Triple("sleep", R.string.turbo_ui_sleep_name, "🌙"),
        Triple("custom", R.string.turbo_ui_custom, "🎛️")
    )
    private fun presetTitle(key: String, title: Int) = when (key) {
        "bw" -> "B&W"
        "hifi" -> "Hi-Res"
        "surround" -> "3D"
        else -> getString(title)
    }
    private fun presetTag(key: String) = when (key) {
        "bass" -> "BASS"; "bw" -> "B&W"; "hifi" -> "HIFI"; "vocal" -> "VOCAL"
        "surround" -> "SPACE"; "game" -> "GAME"; "movie" -> "CINEMA"; "sleep" -> "SLEEP"
        else -> "CUSTOM"
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PiperCoreGate.guard(this, getString(R.string.turbo_sound_title)) { buildPage() }
    }
    private fun buildPage() {
        val page = PhoneAssistantUi.page(this, getString(R.string.turbo_sound_title))
        val hero = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(PhoneAssistantUi.iconBadge(this@TurboSoundActivity, R.drawable.turbo_sound),
                LinearLayout.LayoutParams(dp(55), dp(55)).apply { marginEnd = dp(12) })
            addView(column().apply {
                addView(label(getString(R.string.turbo_sound_title), 21f, true))
                addView(label(getString(R.string.turbo_sound_subtitle), 13f, secondary = true))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        page.addView(hero)
        val engine = card(page, getString(R.string.turbo_sound_section_engine))
        master = SwitchMaterial(this).apply {
            text = getString(R.string.turbo_sound_master); setTextColor(PiperModernUi.textColor(this@TurboSoundActivity))
            setOnCheckedChangeListener { _, on -> if (!rendering) request("enable", Bundle().apply { putBoolean("enabled", on) }) }
        }
        engine.addView(master)
        status = label(getString(R.string.turbo_sound_checking), 13f, secondary = true); engine.addView(status)

        val eq = card(page, getString(R.string.turbo_sound_section_equalizer))
        val tiles = presets.map { (key, title, glyph) ->
            val v = tile(presetTitle(key, title), presetTag(key), glyph) { selectPreset(key) }
            presetTiles[key] = v; key to v
        }
        grid(eq, tiles, 3, 88)
        gap(eq)
        curve = TurboCurveView(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat(); setColor(PiperModernUi.surfaceColor(this@TurboSoundActivity))
                setStroke(dp(1), PiperModernUi.borderColor(this@TurboSoundActivity))
            }
        }
        eq.addView(curve, LinearLayout.LayoutParams(-1, dp(116)))
        gap(eq, 3)
        val bandRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until 10) {
            val band = TurboBandView(this) { value, finished ->
                if (!rendering) {
                    bands[i] = value
                    dragging = !finished
                    showPresetSelection("custom")
                    previewCurve()
                    handler.removeCallbacks(bandCommit)
                    if (finished) sendBands() else handler.postDelayed(bandCommit, 180)
                }
            }
            bandViews += band
            bandRow.addView(band, LinearLayout.LayoutParams(0, dp(188), 1f))
        }
        eq.addView(bandRow)
        eq.addView(label(getString(R.string.turbo_ui_eq_hint), 12f, secondary = true))

        val bass = card(page, getString(R.string.turbo_ui_bass_engine))
        addFlag(bass, "bass", R.string.turbo_sound_bass, R.string.turbo_ui_bass_desc, "♫")
        addFlag(bass, "dynamic", R.string.turbo_ui_dynamic, R.string.turbo_ui_dynamic_desc, "◉")
        addFlag(bass, "adaptive", R.string.turbo_ui_adaptive, R.string.turbo_ui_adaptive_desc, "↻")
        addFlag(bass, "sub", R.string.turbo_ui_sub, R.string.turbo_ui_sub_desc, "▣")
        addFlag(bass, "woofer", R.string.turbo_ui_woofer, R.string.turbo_ui_woofer_desc, "♨")

        val device = card(page, getString(R.string.turbo_ui_device))
        val auto = tile(getString(R.string.turbo_ui_auto), getString(R.string.turbo_ui_auto_desc)) {
            configure { putString("device_mode", "auto") }
        }
        val manual = tile(getString(R.string.turbo_ui_manual), getString(R.string.turbo_ui_manual_desc)) { openDevicePicker() }
        deviceTiles["auto"] = auto; deviceTiles["manual"] = manual
        grid(device, listOf("auto" to auto, "manual" to manual), 2, 72)
        deviceName = label(getString(R.string.turbo_ui_undetected), 16f, true).apply {
            setPadding(dp(10), dp(12), dp(10), dp(12)); isClickable = true
            setOnClickListener { if (state.getString("device_mode") != "auto") openDevicePicker() }
        }
        device.addView(deviceName)
        deviceDetails = label("", 12f, secondary = true); device.addView(deviceDetails)
        warning = label(getString(R.string.turbo_ui_mismatch), 13f).apply {
            setTextColor(0xffd45b43.toInt()); visibility = View.GONE
        }; device.addView(warning)

        val enhance = card(page, getString(R.string.turbo_ui_enhance))
        addFlag(enhance, "vocal", R.string.turbo_ui_vocal, R.string.turbo_ui_vocal_desc, "♩")
        addFlag(enhance, "wide", R.string.turbo_ui_wide, R.string.turbo_ui_wide_desc, "↔")
        addFlag(enhance, "clear_voice", R.string.turbo_ui_clear_voice, R.string.turbo_ui_clear_voice_desc, "◈")
        addFlag(enhance, "air", R.string.turbo_ui_air, R.string.turbo_ui_air_desc, "≋")
        addFlag(enhance, "voice_forward", R.string.turbo_ui_voice_forward, R.string.turbo_ui_voice_forward_desc, "➤")
        addFlag(enhance, "loudness", R.string.turbo_ui_loudness, R.string.turbo_ui_loudness_desc, "◖")
        addFlag(enhance, "spatial", R.string.turbo_ui_spatial, R.string.turbo_ui_spatial_desc, "◎")
        spatialMode = PhoneAssistantUi.button(this, getString(R.string.turbo_ui_spatial_mode)) { openSpatialPicker() }
        enhance.addView(spatialMode)
        addSlider(enhance, "spatial_amount", R.string.turbo_ui_strength, 0, 100, 50)

        val priv = card(page, getString(R.string.turbo_ui_privileged))
        privileged = SwitchMaterial(this).apply {
            text = getString(R.string.turbo_ui_privileged)
            setTextColor(PiperModernUi.textColor(this@TurboSoundActivity))
            setOnCheckedChangeListener { _, on ->
                if (!rendering) {
                    val d = TurboSoundCatalog.find(this@TurboSoundActivity, state.getString("device_id"))
                    val key = if (on && d != null) TurboSoundTuning.signatures.firstOrNull { it.supports(d) }?.key else "off"
                    if (key != null) configure { putString("signature", key) }
                }
            }
        }
        priv.addView(privileged)
        priv.addView(label(getString(R.string.turbo_ui_signature_desc), 12f, secondary = true)); gap(priv)
        priv.addView(label(getString(R.string.turbo_ui_engine), 14f, true)); gap(priv, 6)
        val bose = tile("BOSE 2.1", getString(R.string.turbo_ui_bose_desc)) { configure { putString("engine", "bose") } }
        val qualcomm = tile("Qualcomm", getString(R.string.turbo_ui_qualcomm_desc)) { configure { putString("engine", "qualcomm") } }
        engineTiles["bose"] = bose; engineTiles["qualcomm"] = qualcomm
        grid(priv, listOf("bose" to bose, "qualcomm" to qualcomm), 2, 64)
        gap(priv, 12)
        priv.addView(label(getString(R.string.turbo_ui_sound_profile), 14f, true)); gap(priv, 6)
        val sigs = TurboSoundTuning.signatures.map { s ->
            val v = tile(s.name, "") { configure { putString("signature", s.key) } }
            signatureTiles[s.key] = v; s.key to v
        }
        grid(priv, sigs, 2, 60)

        val controls = card(page, getString(R.string.turbo_ui_controls))
        addSlider(controls, "preamp", R.string.turbo_ui_preamp, -12, 6, 0)
        addSlider(controls, "bass_q", R.string.turbo_ui_bass_q, 5, 40, 14)
        addSlider(controls, "punch", R.string.turbo_ui_punch, 0, 100, 60)
        controls.addView(PhoneAssistantUi.button(this, getString(R.string.turbo_ui_reset_title)) {
            PiperDialog.showConfirm(this, getString(R.string.turbo_ui_reset_title),
                getString(R.string.turbo_ui_reset_confirm), getString(R.string.turbo_ui_apply)) { request("reset") }
        })

        val spec = card(page, getString(R.string.turbo_ui_spectrum))
        val frame = column().apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat(); setColor(PiperModernUi.surfaceColor(this@TurboSoundActivity))
                setStroke(dp(1), PiperModernUi.borderColor(this@TurboSoundActivity))
            }
            setOnClickListener { toggleSpectrum() }
        }
        spectrum = TurboSpectrumView(this)
        spectrumHint = label(getString(R.string.turbo_ui_spectrum_start), 14f, secondary = true).apply { gravity = Gravity.CENTER }
        frame.addView(spectrumHint, LinearLayout.LayoutParams(-1, dp(106)))
        frame.addView(spectrum, LinearLayout.LayoutParams(-1, dp(106)).apply { marginStart = dp(8); marginEnd = dp(8) })
        spectrumFrame = frame; spec.addView(frame)
        spec.addView(PhoneAssistantUi.button(this, getString(R.string.turbo_ui_fps)) { openFpsPicker() })
        val out = card(page, getString(R.string.turbo_ui_output))
        output = label("", 15f, true); out.addView(output)
        gap(out)
        out.addView(label(getString(R.string.turbo_ui_diagnostics), 14f, true))
        diagnostics = label("", 12f, secondary = true); out.addView(diagnostics)
        gap(out)
        noiseButton = PhoneAssistantUi.button(this, getString(R.string.turbo_ui_noise_start)) { toggleNoise() }
        out.addView(noiseButton)
        noiseSwitch = SwitchMaterial(this).apply {
            text = getString(R.string.turbo_ui_noise_bypass)
            setTextColor(PiperModernUi.textColor(this@TurboSoundActivity))
            isEnabled = false
            setOnCheckedChangeListener { _, on ->
                if (!rendering && noise != null) { noiseBypassed = on; configure { putBoolean("bypass", on) } }
            }
        }
        out.addView(noiseSwitch)
        master.isEnabled = false
        presetTiles.values.forEach { it.isEnabled = false }
        switches.values.forEach { it.isEnabled = false }
        request("status")
        handler.postDelayed(poll, 5000)
        updateSpectrumHint()
    }

    private fun addFlag(parent: LinearLayout, key: String, title: Int, description: Int, glyph: String) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(label(glyph, 19f, true).apply {
            gravity = Gravity.CENTER; setTextColor(PiperModernUi.accentColor(this@TurboSoundActivity))
        }, LinearLayout.LayoutParams(dp(36), -2).apply { marginEnd = dp(7) })
        row.addView(column().apply {
            addView(label(getString(title), 15f, true))
            addView(label(getString(description), 12f, secondary = true))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val toggle = SwitchMaterial(this).apply {
            contentDescription = getString(title)
            setOnCheckedChangeListener { _, on -> if (!rendering) configure { putBoolean("flag_" + key, on) } }
        }
        switches[key] = toggle; row.addView(toggle); parent.addView(row)
        parent.addView(View(this).apply { setBackgroundColor(PiperModernUi.borderColor(this@TurboSoundActivity)) },
            LinearLayout.LayoutParams(-1, dp(1)))
    }
    private fun addSlider(parent: LinearLayout, key: String, title: Int, min: Int, max: Int, initial: Int) {
        val caption = label(getString(title) + " · " + initial, 14f, true)
        sliderLabels[key] = caption; parent.addView(caption)
        val slider = SeekBar(this).apply {
            this.max = max - min; progress = initial - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                    caption.text = getString(title) + " · " + sliderText(key, p + min)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    dragging = false
                    val v = progress + min
                    configure { when (key) {
                        "spatial_amount" -> putFloat(key, v / 100f)
                        "bass_q" -> putFloat(key, v / 10f)
                        "preamp" -> putFloat(key, v.toFloat())
                        else -> putInt(key, v)
                    } }
                }
            })
        }
        sliders[key] = slider; parent.addView(slider)
    }
    private fun sliderText(key: String, value: Int) = when (key) {
        "bass_q" -> String.format(Locale.getDefault(), "%.1f", value / 10f)
        "preamp" -> (if (value > 0) "+" else "") + value + " dB"
        else -> value.toString() + "%"
    }
    private fun configure(block: Bundle.() -> Unit) = request("configure", Bundle().apply(block))
    private fun showPresetSelection(key: String) {
        presetTiles.forEach { (id, view) -> styleTile(view, id == key, schemaReady) }
    }
    private fun previewCurve() {
        val base = FloatArray(10) { bands[it] / 10f }
        val driver = TurboSoundCatalog.find(this, state.getString("device_id"))
        curve.values = if (state.getBoolean("enabled") && driver != null) {
            TurboSoundTuning.gains(driver, base, { state.getBoolean("flag_" + it) },
                state.getString("signature"), state.getString("spatial_mode") ?: "wide",
                state.getFloat("spatial_amount", .5f), state.getInt("volume_percent"),
                state.getString("output") != "speaker", state.getFloat("preamp"),
                state.getInt("bass_strength", 1000) / 1000f)
        } else base
    }
    private fun selectPreset(key: String) {
        if (!schemaReady) return
        val driver = TurboSoundCatalog.find(this, state.getString("device_id"))
        if (key != "custom") {
            val values = driver?.presets?.get(key) ?: return
            for (i in bands.indices) bands[i] = kotlin.math.round(values[i] * 10).toInt()
            bandViews.forEachIndexed { i, view -> view.value = bands[i] }
        }
        showPresetSelection(key)
        previewCurve()
        request("preset", Bundle().apply { putString("preset", key) })
    }
    private fun sendBands() {
        configure { putInt("schema", 2); putIntArray("bands", bands.copyOf()) }
    }
    private fun request(action: String, args: Bundle = Bundle()) {
        if (isFinishing || isDestroyed) return
        if (action != "status" && !schemaReady) { Toast.makeText(this, R.string.turbo_ui_update_services, Toast.LENGTH_LONG).show(); return }
        args.putInt("schema", 2)
        val tail = queue.peekLast()
        if (action == "configure" && tail?.first == "configure") tail.second.putAll(args)
        else queue.addLast(action to args)
        pump()
    }
    private fun pump() {
        if (busy || queue.isEmpty()) return
        val (action, args) = queue.removeFirst()
        busy = true
        PiperServicesSdk.invokeTurboSound(this, action, args) { response ->
            busy = false
            if (isFinishing || isDestroyed) return@invokeTurboSound
            if (response.values.getBoolean("background_persistence_limited")) Toast.makeText(this, R.string.turbo_sound_persistence_limited, Toast.LENGTH_LONG).show()
            if (!response.ok) {
                status.text = response.error ?: getString(R.string.turbo_sound_failed)
                if (action != "status") Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
            } else {
                state = response.values
                if (queue.isEmpty() && !dragging) render(state)
            }
            if (queue.isNotEmpty()) pump()
            else if (!response.ok && action != "status") request("status")
        }
    }
    private fun render(s: Bundle) {
        rendering = true
        try {
            schemaReady = s.getInt("turbo_schema", 0) >= 2
            if (!schemaReady) {
                status.text = getString(R.string.turbo_ui_update_services)
                return
            }
            val enabled = s.getBoolean("enabled")
            if (!enabled && noise != null) stopNoise()
            noiseButton.isEnabled = enabled || noise != null
            noiseSwitch.isEnabled = noise != null
            noiseSwitch.isChecked = noiseBypassed
            master.isChecked = enabled
            master.isEnabled = s.getBoolean("supported") || enabled
            status.text = getString(when {
                !s.getBoolean("supported") -> R.string.turbo_ui_no_driver
                !enabled -> R.string.turbo_ui_engine_off
                s.getBoolean("bypassed") -> R.string.turbo_ui_noise_bypass
                !s.getBoolean("active") -> R.string.turbo_ui_engine_lost
                s.getBoolean("fallback") -> R.string.turbo_ui_engine_fallback
                else -> R.string.turbo_ui_engine_active
            })
            presetTiles.forEach { (key, v) -> styleTile(v, key == s.getString("preset", "custom"), s.getBoolean("supported")) }
            s.getIntArray("bands")?.takeIf { it.size == 10 }?.copyInto(bands)
            val freq = s.getFloatArray("frequencies") ?: FloatArray(10)
            bandViews.forEachIndexed { i, v ->
                v.value = bands[i]; v.frequency = freq.getOrElse(i) { 0f }; v.isEnabled = s.getBoolean("supported")
                v.contentDescription = v.frequency.toInt().toString() + " Hz"
                v.alpha = if (v.isEnabled) 1f else .4f
            }
            curve.values = s.getFloatArray("effective_bands") ?: FloatArray(10) { bands[it] / 10f }
            switches.forEach { (key, sw) ->
                sw.isChecked = s.getBoolean("flag_" + key)
                sw.isEnabled = s.getBoolean("supported") && (key != "spatial" || s.getInt("surround_max") > 0)
            }
            val mode = s.getString("device_mode") ?: "auto"
            deviceTiles.forEach { (key, v) -> styleTile(v, key == mode, true) }
            deviceName.text = (if (s.getBoolean("generic_driver")) getString(R.string.turbo_ui_generic_driver)
                else s.getString("device_name") ?: getString(R.string.turbo_ui_undetected)) + if (mode == "auto") "  🔒" else "  ▾"
            deviceDetails.text = listOfNotNull(s.getString("device_speaker"), s.getString("device_chip"),
                s.getString("device_confidence")).filter { it.isNotBlank() }.joinToString(" · ")
            val detected = TurboSoundCatalog.detect(this)
            warning.visibility = if (mode == "manual" && detected != null && detected.id != s.getString("device_id")) View.VISIBLE else View.GONE
            val sig = s.getString("signature") ?: "off"
            privileged.isChecked = sig != "off"
            privileged.isEnabled = s.getBoolean("supported")
            engineTiles.forEach { (key, v) -> styleTile(v, key == s.getString("engine"), sig != "off") }
            val driver = TurboSoundCatalog.find(this, s.getString("device_id"))
            TurboSoundTuning.signatures.forEach { profile ->
                signatureTiles[profile.key]?.let { styleTile(it, profile.key == sig, sig != "off" && driver != null && profile.supports(driver)) }
            }
            val spatial = s.getString("spatial_mode") ?: "wide"
            spatialMode.text = getString(R.string.turbo_ui_spatial_mode) + " · " + spatialLabel(spatial)
            fun slider(key: String, progress: Int) { sliders[key]?.progress = progress }
            slider("preamp", s.getFloat("preamp").toInt() + 12)
            slider("bass_q", (s.getFloat("bass_q", 1.4f) * 10).toInt() - 5)
            slider("punch", s.getInt("punch", 60))
            slider("spatial_amount", (s.getFloat("spatial_amount", .5f) * 100).toInt())
            val g = s.getFloatArray("effective_bands") ?: FloatArray(10)
            val bass = g[0] * .4f + g[1] * .35f + g[2] * .25f
            val route = getString(when (s.getString("output")) {
                "speaker" -> R.string.turbo_ui_route_speaker
                "bt" -> R.string.turbo_ui_route_bluetooth
                "wired" -> R.string.turbo_ui_route_wired
                "usb" -> R.string.turbo_ui_route_usb
                else -> R.string.turbo_ui_route_unknown
            })
            output.text = getString(R.string.turbo_ui_volume) + ": " + s.getInt("volume") + "/" + s.getInt("volume_max") +
                " (" + s.getInt("volume_percent") + "%)\n" + getString(R.string.turbo_ui_total_bass) + ": " +
                String.format(Locale.getDefault(), "%+.1f dB", bass) + "\n" + getString(R.string.turbo_ui_spatial_status) + ": " +
                (if (s.getBoolean("flag_spatial")) ((s.getFloat("spatial_amount") * 100).toInt()).toString() + "%" else getString(R.string.turbo_ui_off)) +
                "\n" + getString(R.string.turbo_ui_adaptive_status) + ": " + getString(if (s.getBoolean("flag_adaptive")) R.string.turbo_ui_on else R.string.turbo_ui_off) +
                "\n" + route
            val native = s.getFloatArray("native_bands")
            val match = native?.size == 10 && g.size == 10 && native.indices.all { abs(native[it] - g[it]) <= .26f }
            diagnostics.text = getString(R.string.turbo_ui_audio_info) + ": " + (s.getString("sample_rate") ?: "—") +
                " Hz / " + (s.getString("frames_per_buffer") ?: "—") + " frames\n" +
                "DP: " + s.getBoolean("dp_enabled") + " · control: " + s.getBoolean("dp_control") +
                " · fallback: " + s.getBoolean("fallback") + " · " + (s.getString("output") ?: "—") +
                (if (native?.size == 10) "\nEQ: " + if (match) "✓" else "✗" else "") +
                (s.getString("effect_detail")?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: "")
        } finally { rendering = false }
    }
    private fun spatialLabel(key: String) = getString(when (key) {
        "cinema" -> R.string.turbo_ui_cinema_mode; "close" -> R.string.turbo_ui_close_mode; else -> R.string.turbo_ui_wide_mode
    })
    private fun openSpatialPicker() = choices(getString(R.string.turbo_ui_spatial_mode),
        listOf("wide", "cinema", "close").map { it to spatialLabel(it) }, state.getString("spatial_mode")) { key ->
        configure { putString("spatial_mode", key) }
    }
    private fun choices(title: String, items: List<Pair<String, String>>, selected: String?, onSelect: (String) -> Unit) {
        val box = column().apply { setPadding(dp(18), dp(18), dp(18), dp(18)) }
        box.addView(label(title, 20f, true)); gap(box)
        lateinit var dialog: Dialog
        items.forEach { (key, text) ->
            val item = tile((if (key == selected) "✓  " else "") + text, "") { dialog.dismiss(); onSelect(key) }
            styleTile(item, key == selected, true)
            box.addView(item, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(6) })
        }
        box.addView(PhoneAssistantUi.button(this, getString(R.string.turbo_ui_close)) { dialog.dismiss() })
        dialog = PiperDialog.createContent(this, box); dialog.show()
    }
    private fun groupLabel(group: String): String = getString(when {
        group.startsWith("Xiaomi MIX") -> R.string.turbo_ui_group_mix
        group.startsWith("Xiaomi (") -> R.string.turbo_ui_group_xiaomi
        group.startsWith("Redmi K") -> R.string.turbo_ui_group_k
        group.startsWith("Redmi Note") -> R.string.turbo_ui_group_note
        else -> R.string.turbo_ui_group_tablet
    })
    private fun openDevicePicker() {
        val drivers = TurboSoundCatalog.drivers(this)
        val box = column().apply { setPadding(dp(18), dp(18), dp(18), dp(18)) }
        box.addView(label(getString(R.string.turbo_ui_driver_picker), 20f, true)); gap(box)
        val search = EditText(this).apply {
            hint = getString(R.string.turbo_ui_search); setSingleLine()
            setTextColor(PiperModernUi.textColor(this@TurboSoundActivity))
            setHintTextColor(PiperModernUi.secondaryTextColor(this@TurboSoundActivity))
        }
        box.addView(search)
        val list = column(); box.addView(list)
        lateinit var dialog: Dialog
        fun fill(query: String) {
            list.removeAllViews()
            drivers.filter { it.name.contains(query, true) || it.id.contains(query, true) }.groupBy { it.group }.forEach { (group, rows) ->
                list.addView(PhoneAssistantUi.section(this, groupLabel(group)))
                rows.forEach { d ->
                    val item = tile((if (state.getString("device_id") == d.id) "✓  " else "") + d.name, "") {
                        dialog.dismiss(); configure { putString("device_mode", "manual"); putString("device_id", d.id) }
                    }
                    styleTile(item, state.getString("device_id") == d.id, true)
                    list.addView(item, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(5) })
                }
            }
        }
        fill("")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { fill(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        box.addView(PhoneAssistantUi.button(this, getString(R.string.turbo_ui_close)) { dialog.dismiss() })
        dialog = PiperDialog.createContent(this, box); dialog.show()
    }
    private fun openFpsPicker() {
        val displayMax = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f
        val rates = listOf(30, 60, 90, 120, 144, 164).filter { it <= displayMax + 1 }
        choices(getString(R.string.turbo_ui_fps), rates.map { it.toString() to (it.toString() + " FPS") }, fps.toString()) {
            fps = it.toInt()
            if (spectrumWanted) { stopSpectrum(); spectrumWanted = true; startSpectrum() }
        }
    }
    private fun toggleSpectrum() {
        if (spectrumWanted) { stopSpectrum(); return }
        PiperDialog.showConfirm(this, getString(R.string.turbo_ui_spectrum),
            getString(R.string.turbo_ui_spectrum_permission), getString(R.string.turbo_ui_apply)) {
            spectrumWanted = true
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startSpectrum()
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    private fun startSpectrum() {
        capture?.stop()
        capture = TurboSpectrumCapture { levels -> runOnUiThread { if (spectrumWanted) spectrum.levels = levels } }
        if (capture?.start(fps) != true) {
            spectrumWanted = false
            Toast.makeText(this, R.string.turbo_ui_spectrum_error, Toast.LENGTH_LONG).show()
        }
        updateSpectrumHint()
    }
    private fun stopSpectrum() {
        spectrumWanted = false; capture?.stop(); capture = null
        if (::spectrumHint.isInitialized) updateSpectrumHint()
    }
    private fun updateSpectrumHint() {
        if (!::spectrumHint.isInitialized) return
        spectrumHint.visibility = if (spectrumWanted) View.GONE else View.VISIBLE
        spectrum.visibility = if (spectrumWanted) View.VISIBLE else View.GONE
        spectrumFrame.contentDescription = getString(if (spectrumWanted) R.string.turbo_ui_spectrum_stop else R.string.turbo_ui_spectrum_start)
    }
    private fun toggleNoise() {
        if (noise != null) { stopNoise(); return }
        if (!state.getBoolean("enabled")) return
        PiperDialog.showConfirm(this, getString(R.string.turbo_ui_noise_start),
            getString(R.string.turbo_ui_noise_notice), getString(R.string.turbo_ui_apply)) {
            val player = TurboPinkNoise(this) { stopNoise() }
            if (!player.start()) { Toast.makeText(this, R.string.turbo_sound_failed, Toast.LENGTH_LONG).show(); return@showConfirm }
            noise = player
            noiseBypassed = false
            noiseButton.text = getString(R.string.turbo_ui_noise_stop)
            noiseSwitch.isEnabled = true
            handler.postDelayed(stopNoiseTask, 25000)
        }
    }
    private fun stopNoise() {
        handler.removeCallbacks(stopNoiseTask)
        noise?.stop(); noise = null
        if (noiseBypassed) {
            noiseBypassed = false
            PiperServicesSdk.invokeTurboSound(this, "configure", Bundle().apply {
                putInt("schema", 2); putBoolean("bypass", false)
            }) { }
        }
        if (::noiseButton.isInitialized) noiseButton.text = getString(R.string.turbo_ui_noise_start)
        if (::noiseSwitch.isInitialized) {
            rendering = true
            noiseSwitch.isChecked = false; noiseSwitch.isEnabled = false
            rendering = false
        }
    }
    override fun onStop() { stopSpectrum(); stopNoise(); super.onStop() }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); stopSpectrum(); super.onDestroy() }
}
