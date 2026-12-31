package com.marco.mlplayer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.marco.mlplayer.audio.DspSettings
import com.marco.mlplayer.audio.EqPart
import org.json.JSONArray
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Preferenze osservabili da Compose e salvate su disco. */
class BoolPref(private val sp: SharedPreferences, private val key: String, def: Boolean) :
    ReadWriteProperty<Any?, Boolean> {
    private var value by mutableStateOf(sp.getBoolean(key, def))
    override fun getValue(thisRef: Any?, property: KProperty<*>): Boolean = value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
        this.value = value
        sp.edit().putBoolean(key, value).apply()
    }
}

class IntPref(private val sp: SharedPreferences, private val key: String, def: Int) :
    ReadWriteProperty<Any?, Int> {
    private var value by mutableStateOf(sp.getInt(key, def))
    override fun getValue(thisRef: Any?, property: KProperty<*>): Int = value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
        this.value = value
        sp.edit().putInt(key, value).apply()
    }
}

class FloatPref(private val sp: SharedPreferences, private val key: String, def: Float) :
    ReadWriteProperty<Any?, Float> {
    private var value by mutableStateOf(sp.getFloat(key, def))
    override fun getValue(thisRef: Any?, property: KProperty<*>): Float = value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) {
        this.value = value
        sp.edit().putFloat(key, value).apply()
    }
}

class StringPref(private val sp: SharedPreferences, private val key: String, def: String) :
    ReadWriteProperty<Any?, String> {
    private var value by mutableStateOf(sp.getString(key, def) ?: def)
    override fun getValue(thisRef: Any?, property: KProperty<*>): String = value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
        this.value = value
        sp.edit().putString(key, value).apply()
    }
}

/** Preset dell'equalizzatore salvato dall'utente (configurazione completa). */
data class UserPreset(val name: String, val part: EqPart)

class Settings(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("mlplayer_settings", Context.MODE_PRIVATE)

    // Aspetto (tema chiaro/scuro, colori e interruttori sono in MLThemeSettings)
    /** Colori dell'app presi dalla copertina del brano in riproduzione. */
    var coverColors by BoolPref(sp, "cover_colors", true)
    /** Cursore del volume nel lettore. */
    var showVolume by BoolPref(sp, "show_volume", true)
    /** Controlla se c'è una versione nuova ogni volta che si apre l'app. */
    var updateCheckOnStart by BoolPref(sp, "update_check_on_start", true)
    /** VU meter nel lettore. */
    var showVu by BoolPref(sp, "show_vu", false)
    /** Informazioni sotto il lettore, a scelta (formato e uscita sono quelle che c'erano già). */
    var infoQuality by BoolPref(sp, "info_quality", true)
    var infoBitrate by BoolPref(sp, "info_bitrate", false)
    var infoChannels by BoolPref(sp, "info_channels", false)
    var infoOutput by BoolPref(sp, "info_output", true)
    var infoLevel by BoolPref(sp, "info_level", false)
    var infoPath by BoolPref(sp, "info_path", false)
    var infoMore by BoolPref(sp, "info_more", false)
    /** Lancette dei VU: 0 = morbide (300 ms), 1 = rapide (120 ms) */
    var vuSpeed by IntPref(sp, "vu_speed", 0)
    /** Riferimento dei VU: livello RMS in dBFS che vale 0 VU (-20/-18/-14/-12), 0 = scala in dBFS di picco. */
    var vuRef by IntPref(sp, "vu_ref", -14)

    /** Curva dell'equalizzatore fissata in alto: scorrendo diventa una striscia compatta. */
    var curvePinned by BoolPref(sp, "curve_pinned", true)
    var coverInMenu by BoolPref(sp, "cover_in_menu", true)
    var keepScreenOn by BoolPref(sp, "keep_screen_on", false)

    /** Sensibilità dell'analizzatore (offset di visualizzazione in dB, -24..+24) */
    var analyzerSens by IntPref(sp, "analyzer_sens", 0)

    // Testi
    /** Dimensione del testo nella pagina Testo (0,7 .. 1,6). */
    /** Animazione del testo: 0 = classico, 1 = Flow, 2 = Halo, 3 = Letter Motion. */
    var lyricsStyle by IntPref(sp, "lyrics_style", 0)
    var lyricsScale by FloatPref(sp, "lyrics_scale", 1f)
    var lyricsTranslate by BoolPref(sp, "lyrics_translate", false)
    var lyricsRomanize by BoolPref(sp, "lyrics_romanize", false)
    /** Salva i testi trovati anche dentro i file (tag LYRICS). */
    var lyricsSaveToFile by BoolPref(sp, "lyrics_save_file", true)

    // Tatto
    var hapticScreen by BoolPref(sp, "haptic_screen", true)

    /** 0 = leggera, 1 = media, 2 = forte */
    var hapticStrength by IntPref(sp, "haptic_strength", 1)

    // Libreria
    var scanOnStart by BoolPref(sp, "scan_on_start", true)
    private var foldersRaw by StringPref(sp, "folders", "")

    val folders: List<String>
        get() = foldersRaw.split('\n').filter { it.isNotBlank() }

    fun addFolder(uri: String) {
        if (uri !in folders) foldersRaw = (folders + uri).joinToString("\n")
    }

    fun removeFolder(uri: String) {
        foldersRaw = folders.filter { it != uri }.joinToString("\n")
    }

    /** Ordine di Brani e Album (posizione in SongSort e AlbumSort). */
    var songSort by IntPref(sp, "song_sort", 0)
    var albumSort by IntPref(sp, "album_sort", 0)

    // Riproduzione
    var shuffle by BoolPref(sp, "shuffle", false)

    /** 0 = no, 1 = tutto, 2 = brano singolo */
    var repeatMode by IntPref(sp, "repeat", 0)
    /** Uscita adattiva: bit e kHz scelti in base al DAC o alle casse collegate */
    var adaptiveOutput by BoolPref(sp, "adaptive_output", true)
    /** Uscita USB esclusiva: il PCM va dritto al DAC con il driver USB, senza mixer di Android. */
    var usbExclusive by BoolPref(sp, "usb_exclusive", false)
    /** Uscita diretta sulle uscite del telefono (AudioTrack DIRECT o AAudio esclusiva). */
    var directOutput by BoolPref(sp, "direct_output", false)
    /** Bit-perfect: niente DSP, niente ricampionamento, niente volume software (al 100%). */
    var bitPerfect by BoolPref(sp, "bit_perfect", false)
    var volume by FloatPref(sp, "volume", 1f)

    // Analizzatore
    var meterRef by IntPref(sp, "meter_ref", -12)

    // Debug
    var verboseLog by BoolPref(sp, "verbose_log", false)

    // AutoMix
    /** AutoMix: i brani si sovrappongono, a ritmo quando i tempi sono vicini. */
    var autoMix by BoolPref(sp, "automix", false)
    /** Durata del passaggio di AutoMix in secondi: 11 = automatica, 12..30 fissa. */
    var autoMixSeconds by IntPref(sp, "automix_seconds", 11)
    /** Scambio dei bassi a tempo durante il passaggio. */
    var autoMixBassSwap by BoolPref(sp, "automix_bass_swap", true)
    /** Modalità DJ di AutoMix: passaggi di 64/32/16 battute, BPM fino al 20%, tonalità ignorata. */
    var autoMixDj by BoolPref(sp, "automix_dj", false)

    // Equalizzatore
    /** Loudness misurata dei brani senza tag ReplayGain. */
    val loudnessCache = com.marco.mlplayer.audio.LoudnessCache(sp)

    private var dspState by mutableStateOf(
        DspSettings.fromJson(sp.getString("dsp", null) ?: sp.getString("eq", null))
    )

    var onDspChanged: ((DspSettings) -> Unit)? = null

    /** Un equalizzatore per ogni uscita audio (vedi [com.marco.mlplayer.audio.DeviceEqSwitcher]). */
    val eqProfiles = com.marco.mlplayer.audio.DeviceEqProfiles(
        { sp.getString(it, null) },
        { k, v -> sp.edit().putString(k, v).apply() },
    )

    /** Applica l'equalizzatore indicato da [eqProfiles] (null = resta quello che c'è). */
    fun applyDsp(v: DspSettings?) {
        if (v != null && v != dspState) dsp = v
    }

    var dsp: DspSettings
        get() = dspState
        set(v) {
            dspState = v
            sp.edit().putString("dsp", v.toJson().toString()).apply()
            eqProfiles.remember(v)
            onDspChanged?.invoke(v)
        }

    fun updateDsp(block: (DspSettings) -> DspSettings) {
        dsp = block(dspState)
    }

    // Preset utente (solo la parte equalizzatore)
    private var presetsRaw by StringPref(sp, "eq_user_presets", "[]")

    val userPresets: List<UserPreset>
        get() = try {
            val a = JSONArray(presetsRaw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.getJSONObject(i)
                val p = o.optJSONObject("part")
                val part = p?.let { EqPart.fromJson(it) }
                    ?: p?.let { old -> legacyPart(old) }  // preset della versione 2 (15 bande)
                    ?: o.optString("cfg", "").takeIf { it.isNotEmpty() }?.let { DspSettings.fromJson(it).eqPart() }  // versione 1
                part?.let { UserPreset(o.getString("name"), it) }
            }
        } catch (_: Exception) {
            emptyList()
        }

    private fun legacyPart(o: JSONObject): EqPart? {
        val ga = o.optJSONArray("graphic") ?: return null
        val f = DspSettings.freqsFor(15)
        return EqPart(f, List(15) { ga.optDouble(it, 0.0).toFloat() }, o.optDouble("pre", 0.0).toFloat())
    }

    /** Salva (o sostituisce, se il nome esiste già) un preset. */
    fun saveUserPreset(name: String, part: EqPart) {
        val n = name.trim().take(24)
        if (n.isEmpty()) return
        writePresets(userPresets.filter { !it.name.equals(n, ignoreCase = true) } + UserPreset(n, part))
    }

    fun deleteUserPreset(name: String) {
        writePresets(userPresets.filter { it.name != name })
    }

    private fun writePresets(list: List<UserPreset>) {
        val a = JSONArray()
        for (p in list) a.put(JSONObject().put("name", p.name).put("part", p.part.toJson()))
        presetsRaw = a.toString()
    }

}
