package com.piperos.services.sdk.audio

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Device data shipped with the SDK. Values are estimates unless calibration says anchored. */
data class TurboSoundDriver(
    val id: String, val name: String, val group: String, val deviceClass: String,
    val chip: String, val speaker: String, val confidence: String, val calibration: String,
    val detectKeys: List<String>, val frequencies: FloatArray, val cutoffs: FloatArray,
    val mbcThreshold: Float, val mbcRatio: Float, val mbcPostGain: Float,
    val limiterThreshold: Float, val limiterRelease: Float, val caps: FloatArray,
    val surroundMax: Int, val bassQ: Float, val subDefault: Boolean,
    val presets: Map<String, FloatArray>
)

object TurboSoundCatalog {
    const val ASSET_DIR = "turbo_sound/devices"
    /** Conservative fallback for devices without a verified model match. */
    val generic = TurboSoundDriver(
        "generic", "Generic compatibility", "Compatibility", "generic", "", "",
        "generic", "conservative", emptyList(),
        floatArrayOf(55f, 120f, 240f, 450f, 750f, 1100f, 2200f, 4500f, 8000f, 16000f),
        floatArrayOf(230f, 800f, 2800f), -18f, 3f, 1.5f, -2f, 70f,
        floatArrayOf(3f, 5f, 6f), 500, 1.4f, false,
        mapOf(
            "bass" to floatArrayOf(2f, 3f, 3f, 1f, 0f, 0f, 0f, 0f, 1f, 1f),
            "bw" to floatArrayOf(2f, 3f, 2f, 1f, -1f, -1f, 0f, 1f, 2f, 2f),
            "hifi" to floatArrayOf(1f, 2f, 2f, 0f, -1f, -1f, 0f, 1f, 2f, 3f),
            "vocal" to floatArrayOf(-2f, -1f, 0f, 1f, 2f, 3f, 2f, 1f, 0f, -1f),
            "surround" to floatArrayOf(-1f, 0f, 1f, -1f, -2f, -1f, 1f, 3f, 4f, 3f),
            "game" to floatArrayOf(0f, 1f, 2f, 0f, 1f, 2f, 3f, 2f, 0f, -1f),
            "movie" to floatArrayOf(3f, 2f, 1f, 0f, 1f, 1f, 1f, 2f, 3f, 2f),
            "sleep" to floatArrayOf(2f, 2f, 1f, 0f, -1f, -2f, -1f, 0f, -2f, -3f),
            "custom" to FloatArray(10)
        )
    )
    private val order = listOf("xiaomi-17-ultra-bao-g-m-b-n-leica","xiaomi-17-pro-max","xiaomi-17-pro","xiaomi-17-max","xiaomi-17","xiaomi-17t-pro","xiaomi-17t","xiaomi-15-ultra","xiaomi-15s-pro","xiaomi-15-pro","xiaomi-15","xiaomi-14-ultra","xiaomi-14-pro","xiaomi-14","xiaomi-13-ultra","xiaomi-13-pro","xiaomi-13","xiaomi-civi-5-pro","xiaomi-civi-4-pro","xiaomi-mix-fold-4","xiaomi-mix-fold-3","xiaomi-mix-flip-2","xiaomi-mix-flip","redmi-k100-pro-max","redmi-k100-pro","redmi-k90-pro-max","redmi-k90-max","redmi-k90-ultra-b-n-ch-t-n","redmi-k90","redmi-k80-pro","redmi-k80-ultra-b-n-ch-t-n","redmi-k80","redmi-k70-pro","redmi-k70-ultra-b-n-ch-t-n","redmi-k70","redmi-k70e","redmi-k60-ultra-b-n-ch-t-n","redmi-turbo-5-max","redmi-turbo-5","redmi-turbo-4-pro","redmi-turbo-4","redmi-turbo-3","redmi-note-17-pro","redmi-note-17","redmi-note-15-pro-plus","redmi-note-15-pro","redmi-note-15","redmi-note-15r-pro","redmi-note-15r","redmi-note-14-pro-plus","redmi-note-14-pro","redmi-note-14-5g","redmi-17-5g","redmi-15r-5g","redmi-r70m-5g","redmi-r70-5g","redmi-m100","xiaomi-pad-8-pro","xiaomi-pad-8","xiaomi-pad-7-ultra","xiaomi-pad-7s-pro-12-5","xiaomi-pad-7-pro","xiaomi-pad-7","xiaomi-pad-6s-pro","redmi-k-pad-2","redmi-k-pad","redmi-pad-2-pro-5g","redmi-pad-2-pro","redmi-pad-2","redmi-pad-2-se-4g","redmi-pad-2-se")
    val presetKeys = listOf("bass", "bw", "hifi", "vocal", "surround", "game", "movie", "sleep", "custom")
    @Volatile private var cached: List<TurboSoundDriver>? = null

    fun drivers(context: Context): List<TurboSoundDriver> = cached ?: synchronized(this) {
        cached ?: context.applicationContext.assets.list(ASSET_DIR).orEmpty()
            .filter { it.endsWith(".json") }.sorted().mapNotNull { file ->
                runCatching {
                    val json = context.applicationContext.assets.open("$ASSET_DIR/$file").bufferedReader().use { JSONObject(it.readText()) }
                    val d = json.getJSONObject("driver")
                    val presets = json.getJSONObject("presets")
                    fun floats(obj: JSONObject, key: String, size: Int): FloatArray {
                        val a = obj.getJSONArray(key)
                        require(a.length() == size)
                        return FloatArray(size) { a.getDouble(it).toFloat() }
                    }
                    TurboSoundDriver(
                        json.getString("id"), json.getString("name"), json.optString("group"),
                        json.optString("class"), json.optString("chip"), json.optString("speaker"),
                        json.optString("confidence"), json.optString("calibration"),
                        json.optString("detectKeys").split(',').map(String::trim).filter { it.isNotEmpty() },
                        floats(d, "freqs", 10), floats(d, "mbcCutoffs", 3),
                        d.getDouble("mbcThreshold").toFloat(), d.getDouble("mbcRatio").toFloat(),
                        d.getDouble("mbcPostGain").toFloat(), d.getDouble("limiterThreshold").toFloat(),
                        d.getDouble("limiterRelease").toFloat(), floats(d, "caps", 3),
                        d.getInt("surroundMax").coerceIn(0, 1000), json.optDouble("bassQ", 1.4).toFloat(),
                        json.optBoolean("subDefault", false), presetKeys.associateWith { floats(presets, it, 10) }
                    )
                }.getOrNull()
            }.sortedBy { order.indexOf(it.id).let { n -> if (n < 0) Int.MAX_VALUE else n } }
            .also { cached = it }
    }

    fun find(context: Context, id: String?): TurboSoundDriver? =
        if (id == generic.id) generic else drivers(context).firstOrNull { it.id == id }

    private fun groupOrder(group: String): Int = when {
        group.startsWith("Xiaomi (") -> 0
        group.startsWith("Xiaomi MIX") -> 1
        group.startsWith("Redmi K") -> 2
        group.startsWith("Redmi Note") -> 3
        else -> 4
    }

    private fun normalized(value: String): String = Normalizer.normalize(value.replace("+", " plus "), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Never substitute another model when identification is ambiguous or missing. */
    fun detect(context: Context): TurboSoundDriver? {
        fun property(key: String): String = runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            cls.getMethod("get", String::class.java).invoke(null, key) as? String ?: ""
        }.getOrDefault("")
        val all = drivers(context)
        val market = normalized(property("ro.product.marketname"))
        if (market.isNotEmpty()) {
            val exact = all.filter { normalized(it.name.substringBefore(" (")) == market }
            if (exact.size == 1) return exact.first()
        }
        val values = listOf(Build.MODEL, Build.DEVICE, Build.BRAND, Build.MANUFACTURER, Build.PRODUCT, Build.BOARD,
            property("ro.product.name"), property("ro.product.board"),
            property("ro.build.fingerprint"), property("ro.product.mod_device"))
            .map(::normalized).filter { it.isNotEmpty() }
        val matches = all.mapNotNull { driver ->
            val names = (driver.detectKeys + driver.name.substringBefore(" (") + driver.id)
                .map(::normalized).filter { it.length >= 4 }
            val score = names.maxOfOrNull { key ->
                values.maxOfOrNull { value ->
                    when {
                        value == key -> 1000 + key.length
                        (" " + value + " ").contains(" " + key + " ") -> key.length
                        else -> 0
                    }
                } ?: 0
            } ?: 0
            if (score > 0) driver to score else null
        }
        val best = matches.maxOfOrNull { it.second } ?: return null
        return matches.filter { it.second == best }.singleOrNull()?.first
    }

}

data class TurboSignature(val key: String, val name: String, val delta: FloatArray,
    val spatial: Float, val dynamic: Boolean, val classes: Set<String>? = null) {
    fun supports(driver: TurboSoundDriver) = classes == null || driver.deviceClass in classes ||
        (driver.deviceClass == "note" && driver.speaker.contains("loa kép", ignoreCase = true))
}

/** Shared tuning rules; Services applies these again before writing to the audio engine. */
object TurboSoundTuning {
    private val stereo = setOf("sym1115", "triple21", "coaxial", "fold", "tabdual", "tabquad", "tab6", "tab8", "tabse", "asym1014", "asym1216")
    val signatures = listOf(
        TurboSignature("bose", "BOSE", floatArrayOf(2f,3.5f,3f,1.5f,.5f,0f,.5f,0f,-1f,-2.5f), .50f, true, stereo),
        TurboSignature("dolby", "Dolby", floatArrayOf(3f,4f,2.5f,.5f,-1f,-.5f,1f,2f,2.5f,1.5f), .95f, true),
        TurboSignature("dirac", "Dirac", floatArrayOf(1.5f,2.5f,2f,1f,0f,0f,.5f,1f,.5f,-1f), .75f, true,
            setOf("sym1115","triple21","coaxial","fold","tabdual","tabquad","tab6","tab8","tabse")),
        TurboSignature("senn", "Sennheiser", floatArrayOf(0f,2f,2.5f,1.5f,1f,1.5f,1.5f,-.5f,-1.5f,-2.5f), .30f, false),
        TurboSignature("harman", "Harman Kardon", floatArrayOf(3f,4f,3f,1f,0f,0f,1f,1.5f,.5f,-1f), .60f, true,
            setOf("sym1115","triple21","coaxial","fold","tabdual","tabquad","tab6","tab8","asym1014")),
        TurboSignature("jbl", "JBL", floatArrayOf(4f,5f,3.5f,.5f,-1f,-1.5f,0f,2f,4.5f,2f), .50f, true),
        TurboSignature("audio", "Audio-Technica", floatArrayOf(-1.5f,-.5f,0f,.5f,1f,2.5f,3.5f,3f,2.5f,1.5f), .40f, false)
    )
    val flags = listOf("bass", "dynamic", "sub", "woofer", "vocal", "wide", "clear_voice",
        "air", "voice_forward", "loudness", "adaptive", "spatial")

    fun gains(driver: TurboSoundDriver, base: FloatArray, enabled: (String) -> Boolean,
        signature: String?, spatialMode: String, spatialAmount: Float, volumePercent: Int,
        personalOutput: Boolean, preamp: Float, bassAmount: Float = 1f): FloatArray {
        val g = FloatArray(10) { base.getOrElse(it) { 0f }.coerceIn(-15f, 15f) }
        fun add(delta: FloatArray, scale: Float = 1f) { for (i in g.indices) g[i] += delta[i] * scale }
        fun delta(vararg values: Float) = FloatArray(10) { values.getOrElse(it) { 0f } }
        if (enabled("vocal")) add(delta(0f,0f,0f,2f,3f,2f))
        if (enabled("bass")) add(delta(4f,4f,2f), bassAmount.coerceIn(0f, 1f))
        if (enabled("dynamic")) add(delta(10f,8f,5f,2f))
        if (enabled("sub")) add(delta(5f,3f))
        if (enabled("voice_forward")) add(delta(0f,0f,0f,0f,2f,1f))
        if (enabled("wide")) add(delta(1.5f,1f,0f,0f,-1f,-1f,0f,0f,2.5f,3f))
        if (enabled("clear_voice")) add(delta(0f,0f,0f,2.5f,3.5f,3f,1.5f))
        if (enabled("woofer")) add(delta(4.5f,3.5f,-1.5f,-2f,-2.5f,0f,0f,0f,1.5f,2f))
        if (enabled("air")) add(delta(0f,0f,0f,0f,0f,0f,0f,0f,2f,3f))
        if (enabled("loudness")) add(delta(1.5f,1f,0f,0f,0f,0f,0f,0f,1f,1.5f))
        signatures.firstOrNull { it.key == signature && it.supports(driver) }?.let { add(it.delta) }
        if (enabled("spatial") && driver.surroundMax > 0) {
            val shape = when (spatialMode) {
                "cinema" -> delta(2f,3f,2f,-1f,-2f,0f,1f,3f,4f,5f)
                "close" -> delta(-1f,-1f,-1f,0f,2f,3f,2f,1f,0f,-1f)
                else -> delta(-1f,-.5f,0f,-2f,-3f,-1f,2f,4f,5f,4f)
            }
            add(shape, spatialAmount.coerceIn(0f, 1f))
        }
        if (enabled("adaptive")) {
            val trim = when { volumePercent <= 19 -> 5f; volumePercent <= 38 -> 3f
                volumePercent <= 63 -> 1f; volumePercent <= 81 -> 0f; else -> -2f }
            g[0] += trim; g[1] += trim * .7f; g[2] += trim * .4f
        }
        for (i in g.indices) {
            if (i < 3) g[i] = g[i].coerceAtMost(driver.caps[i])
            if (personalOutput) g[i] *= .65f
            if (preamp != 0f) g[i] += preamp.coerceIn(-12f, 6f) - .5f
            g[i] *= if (g[i] > 0) .85f else .92f
            g[i] = (kotlin.math.round(g[i] * 2) / 2).coerceIn(-15f, 15f)
            if (i < 3) g[i] = g[i].coerceAtMost(driver.caps[i])
        }
        return g
    }
}
