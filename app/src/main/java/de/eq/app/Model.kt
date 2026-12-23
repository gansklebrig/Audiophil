package de.eq.app

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

const val MODE_GRAPHIC = 0
const val MODE_PARAMETRIC = 1

/** Kanal eines Filters: beide Seiten, nur links, nur rechts. */
const val CH_BOTH = 0
const val CH_LEFT = 1
const val CH_RIGHT = 2
val CHANNEL_NAMES = listOf("Beide Seiten", "Nur links", "Nur rechts")

/** Filtertypen des parametrischen EQ. */
object FilterType {
    const val PEAK = 0
    const val LOW_SHELF = 1
    const val HIGH_SHELF = 2
    const val LOW_PASS = 3
    const val HIGH_PASS = 4

    val names = listOf("Glocke (Peak)", "Low-Shelf (Bass)", "High-Shelf (Höhen)", "Tiefpass", "Hochpass")

    /** Tief-/Hochpass haben keine Verstärkung, nur Frequenz und Güte. */
    fun hasGain(type: Int) = type == PEAK || type == LOW_SHELF || type == HIGH_SHELF
}

/** Ein Filter des parametrischen EQ. Frequenz in Hz, Verstärkung in dB, Güte Q, Kanal (CH_*). */
data class PFilter(
    val type: Int = FilterType.PEAK,
    val freq: Float = 1000f,
    val gain: Float = 0f,
    val q: Float = 1f,
    val on: Boolean = true,
    val channel: Int = CH_BOTH,
) {
    /** Wirkt dieser Filter auf Kanal [ch] (0 = links, 1 = rechts)? */
    fun appliesTo(ch: Int) = channel == CH_BOTH || channel == ch + 1

    fun toJson(): JSONObject = JSONObject()
        .put("type", type)
        .put("freq", freq.toDouble())
        .put("gain", gain.toDouble())
        .put("q", q.toDouble())
        .put("on", on)
        .put("ch", channel)

    companion object {
        /** Liest einen Filter; unsinnige Werte (auch NaN aus fremden Dateien) werden in den gültigen Bereich gebracht. */
        fun fromJson(o: JSONObject) = PFilter(
            o.optInt("type", FilterType.PEAK).coerceIn(FilterType.PEAK, FilterType.HIGH_PASS),
            safe(o.optDouble("freq", 1000.0), 1000.0).coerceIn(20f, 20000f),
            safe(o.optDouble("gain", 0.0), 0.0).coerceIn(-30f, 30f),
            safe(o.optDouble("q", 1.0), 1.0).coerceIn(0.1f, 10f),
            o.optBoolean("on", true),
            o.optInt("ch", CH_BOTH).coerceIn(CH_BOTH, CH_RIGHT),
        )
    }
}

/** Endliche Zahl als Float, sonst [def]. */
internal fun safe(v: Double, def: Double): Float = (if (v.isNaN() || v.isInfinite()) def else v).toFloat()

private fun filtersToJson(list: List<PFilter>) = JSONArray().also { a -> list.forEach { a.put(it.toJson()) } }
/** Kaputte Einträge werden übersprungen statt den ganzen Import scheitern zu lassen. */
private fun filtersFromJson(a: JSONArray?): List<PFilter>? =
    a?.let { arr -> (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { runCatching { PFilter.fromJson(it) }.getOrNull() } }.take(20) }

/**
 * Kompletter Klangzustand – genau das, was in einem ★-Profil gespeichert wird.
 *  bands/bass gehören zum Band-EQ, filters/preamp zum parametrischen EQ,
 *  alles andere gilt für beide.
 */
data class EqState(
    val mode: Int = MODE_GRAPHIC,
    val bands: IntArray = IntArray(0),          // Millibel je Geräteband
    val bass: Int = 0,                          // 0..1000
    val loudness: Int = 0,                      // Millibel, 0..1500
    val filters: List<PFilter> = DEFAULT_FILTERS,
    val preamp: Float = 0f,                     // dB
    val limiter: Boolean = true,
    val limiterThreshold: Float = -1f,          // dB
    val balance: Int = 0,                       // -100 (nur links) .. +100 (nur rechts)
    val hearing: List<PFilter> = emptyList(),   // Hörkorrektur aus dem Hörtest (je Ohr)
    val hearingOn: Boolean = true,
    val hearingAmount: Int = 100,               // Stärke der Hörkorrektur in %
    val hearingDate: Long = 0L,
    val loudComp: Int = 0,                      // Lautheitsausgleich 0..100 %
    val night: Int = 0,                         // Nachtmodus / Kompressor 0..100 %
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mode", mode)
        put("bands", JSONArray(bands.toList()))
        put("bass", bass)
        put("loudness", loudness)
        put("filters", filtersToJson(filters))
        put("preamp", preamp.toDouble())
        put("limiter", limiter)
        put("limiterThreshold", limiterThreshold.toDouble())
        put("balance", balance)
        put("hearing", filtersToJson(hearing))
        put("hearingOn", hearingOn)
        put("hearingAmount", hearingAmount)
        put("hearingDate", hearingDate)
        put("loudComp", loudComp)
        put("night", night)
    }

    /** Ist eine Hörkorrektur vorhanden und eingeschaltet? */
    val hearingActive get() = hearingOn && hearing.isNotEmpty() && hearingAmount > 0

    companion object {
        val DEFAULT_FILTERS = listOf(
            PFilter(FilterType.LOW_SHELF, 105f, 0f, 0.7f),
            PFilter(FilterType.PEAK, 250f, 0f, 1f),
            PFilter(FilterType.PEAK, 1000f, 0f, 1f),
            PFilter(FilterType.PEAK, 4000f, 0f, 1f),
            PFilter(FilterType.HIGH_SHELF, 10000f, 0f, 0.7f),
        )

        /** Liest auch Profile älterer App-Versionen (fehlende Felder bekommen Standardwerte). */
        fun fromJson(o: JSONObject): EqState {
            val b = o.optJSONArray("bands") ?: JSONArray()
            return EqState(
                mode = o.optInt("mode", MODE_GRAPHIC).coerceIn(MODE_GRAPHIC, MODE_PARAMETRIC),
                bands = IntArray(b.length()) { b.optInt(it).coerceIn(-3000, 3000) },
                bass = o.optInt("bass", 0).coerceIn(0, 1000),
                loudness = o.optInt("loudness", 0).coerceIn(0, 1500),
                filters = filtersFromJson(o.optJSONArray("filters")) ?: DEFAULT_FILTERS,
                preamp = safe(o.optDouble("preamp", 0.0), 0.0).coerceIn(-20f, 10f),
                limiter = o.optBoolean("limiter", true),
                limiterThreshold = safe(o.optDouble("limiterThreshold", -1.0), -1.0).coerceIn(-12f, 0f),
                balance = o.optInt("balance", 0).coerceIn(-100, 100),
                hearing = filtersFromJson(o.optJSONArray("hearing")) ?: emptyList(),
                hearingOn = o.optBoolean("hearingOn", true),
                hearingAmount = o.optInt("hearingAmount", 100).coerceIn(0, 150),
                hearingDate = o.optLong("hearingDate", 0L),
                loudComp = o.optInt("loudComp", 0).coerceIn(0, 100),
                night = o.optInt("night", 0).coerceIn(0, 100),
            )
        }
    }
}

data class Profile(val name: String, val state: EqState) {
    fun toJson(): JSONObject = state.toJson().put("name", name)

    companion object {
        fun fromJson(o: JSONObject) = Profile(o.getString("name"), EqState.fromJson(o))
    }
}

/**
 * Mathematik des parametrischen EQ.
 *
 * Jeder Filter wird als klassischer Biquad (RBJ Audio-EQ-Cookbook) berechnet.
 * Android bietet systemweit keinen echten parametrischen EQ, aber mit DynamicsProcessing
 * einen EQ mit vielen frei platzierbaren Bändern je Kanal. Wir berechnen deshalb die exakte
 * Gesamtkurve und tasten sie auf diese feinen Bänder ab.
 */
object ParamEq {
    private const val FS = 48000.0

    /** Verstärkung eines einzelnen Filters bei [freq] Hz, in dB. */
    /** Biquad-Koeffizienten (b0, b1, b2, a0, a1, a2) nach dem RBJ-Cookbook für Abtastrate [fs]. */
    fun coeffs(f: PFilter, fs: Double = FS): DoubleArray {
        val w0 = 2 * PI * f.freq.toDouble().coerceIn(10.0, fs * 0.48) / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2 * f.q.toDouble().coerceAtLeast(0.05))
        val a = 10.0.pow(f.gain / 40.0)
        val sa = 2 * sqrt(a) * alpha

        val b0: Double; val b1: Double; val b2: Double
        val a0: Double; val a1: Double; val a2: Double
        when (f.type) {
            FilterType.LOW_SHELF -> {
                b0 = a * ((a + 1) - (a - 1) * cw + sa)
                b1 = 2 * a * ((a - 1) - (a + 1) * cw)
                b2 = a * ((a + 1) - (a - 1) * cw - sa)
                a0 = (a + 1) + (a - 1) * cw + sa
                a1 = -2 * ((a - 1) + (a + 1) * cw)
                a2 = (a + 1) + (a - 1) * cw - sa
            }
            FilterType.HIGH_SHELF -> {
                b0 = a * ((a + 1) + (a - 1) * cw + sa)
                b1 = -2 * a * ((a - 1) + (a + 1) * cw)
                b2 = a * ((a + 1) + (a - 1) * cw - sa)
                a0 = (a + 1) - (a - 1) * cw + sa
                a1 = 2 * ((a - 1) - (a + 1) * cw)
                a2 = (a + 1) - (a - 1) * cw - sa
            }
            FilterType.LOW_PASS -> {
                b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = (1 - cw) / 2
                a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha
            }
            FilterType.HIGH_PASS -> {
                b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = (1 + cw) / 2
                a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha
            }
            else -> { // PEAK
                b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a
                a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a
            }
        }
        return doubleArrayOf(b0, b1, b2, a0, a1, a2)
    }

    fun filterDb(f: PFilter, freq: Double): Double {
        if (!f.on) return 0.0
        val c = coeffs(f, FS)
        val b0 = c[0]; val b1 = c[1]; val b2 = c[2]; val a0 = c[3]; val a1 = c[4]; val a2 = c[5]
        val w = 2 * PI * freq / FS
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = b0 + b1 * c1 + b2 * c2; val ni = -(b1 * s1 + b2 * s2)
        val dr = a0 + a1 * c1 + a2 * c2; val di = -(a1 * s1 + a2 * s2)
        val num = (nr * nr + ni * ni).coerceAtLeast(1e-20)
        val den = (dr * dr + di * di).coerceAtLeast(1e-20)
        return 10 * log10(num / den)
    }

    /** Summe einer Filterliste auf Kanal [ch] (0 = links, 1 = rechts). */
    fun sumDb(filters: List<PFilter>, freq: Double, ch: Int): Double =
        filters.sumOf { if (it.appliesTo(ch)) filterDb(it, freq) else 0.0 }

    /** Kurve des parametrischen EQ (Vorverstärkung + Filter) auf Kanal [ch]. */
    fun response(s: EqState, freq: Double, ch: Int = 0): Double =
        s.preamp + sumDb(s.filters, freq, ch)

    /** Unterscheiden sich linker und rechter Kanal? */
    fun isStereo(filters: List<PFilter>) = filters.any { it.channel != CH_BOTH }

    /**
     * Lautheitsausgleich: Bei leiser Wiedergabe hört das Ohr Bass und Höhen schwächer
     * (Kurven gleicher Lautstärke, ISO 226). [volume] = Handy-Lautstärke 0..1.
     */
    fun loudnessFilters(strength: Int, volume: Float): List<PFilter> {
        val k = (strength / 100f) * (1f - volume.coerceIn(0f, 1f))
        if (k <= 0.001f) return emptyList()
        return listOf(
            PFilter(FilterType.LOW_SHELF, 120f, MAX_LOUD_BASS * k, 0.7f),
            PFilter(FilterType.HIGH_SHELF, 9000f, MAX_LOUD_TREBLE * k, 0.7f),
        )
    }
    const val MAX_LOUD_BASS = 12f
    const val MAX_LOUD_TREBLE = 4f

    /**
     * Gesamte Zusatzkurve, die über DynamicsProcessing läuft, für Kanal [ch]:
     * parametrischer EQ (falls gewählt) + Hörkorrektur + Lautheitsausgleich.
     */
    fun totalDb(s: EqState, freq: Double, ch: Int, parametric: Boolean, loud: List<PFilter>): Double {
        var g = 0.0
        if (parametric) g += response(s, freq, ch)
        if (s.hearingActive) g += sumDb(s.hearing, freq, ch) * s.hearingAmount / 100.0
        if (loud.isNotEmpty()) g += sumDb(loud, freq, ch)
        return g
    }

    /** Obere Grenzfrequenzen von [n] logarithmisch verteilten Bändern zwischen 20 Hz und 20 kHz. */
    fun cutoffs(n: Int) = FloatArray(n) { (20.0 * 1000.0.pow((it + 1).toDouble() / n)).toFloat() }
        .also { it[n - 1] = 24000f }   // letztes Band bis zur halben Abtastrate, sonst bliebe > 20 kHz ohne Pegel

    /** Geometrische Bandmitten zu [cut]. */
    fun centers(cut: FloatArray) = DoubleArray(cut.size) { i ->
        val lo = if (i == 0) cut[0] * cut[0] / cut[1] else cut[i - 1]
        sqrt(lo.toDouble() * cut[i])
    }

    /**
     * Bandgrenzen so verschieben, dass jeder schmale Glockenfilter (Q ≥ 2) genau in einer Bandmitte liegt.
     * Abgetastet wird die Kurve in der Bandmitte – ohne Ausrichtung träfe man die Spitze einer schmalen
     * Absenkung meist nicht und sie fiele 1–3 dB zu flach aus.
     */
    fun alignedCutoffs(base: FloatArray, filters: List<PFilter>): FloatArray {
        val cut = base.copyOf()
        val n = cut.size
        if (n < 4) return cut
        val used = BooleanArray(n)
        val narrow = filters
            .filter { it.on && it.type == FilterType.PEAK && it.q >= 2f && abs(it.gain) >= 1f }
            .sortedByDescending { abs(it.gain) }
        for (f in narrow) {
            val c = centers(cut)
            val fc = f.freq.toDouble()
            // nächstgelegenes, noch freies Band (nicht das erste/letzte)
            var best = -1; var bestD = Double.MAX_VALUE
            for (i in 1 until n - 1) {
                if (used[i - 1] || used[i] || used[i + 1]) continue
                val d = abs(ln(c[i] / fc))
                if (d < bestD) { bestD = d; best = i }
            }
            if (best < 0 || bestD > ln(2.0)) continue
            val r = fc / c[best]
            val lo = cut[best - 1] * r
            val hi = cut[best] * r
            val prev = if (best >= 2) cut[best - 2].toDouble() else 10.0
            if (lo <= prev * 1.01 || hi >= cut[best + 1] / 1.01) continue
            cut[best - 1] = lo.toFloat()
            cut[best] = hi.toFloat()
            used[best - 1] = true; used[best] = true; used[best + 1] = true
        }
        return cut
    }

    /**
     * Wie weit die Gesamtkurve über 0 dB hinausgeht (beide Kanäle, 20 Hz – 20 kHz), in dB ≥ 0.
     * [graphicMaxDb] = höchste Anhebung des Band-EQ, der außerhalb dieser Kurve läuft.
     */
    fun peakDb(s: EqState, parametric: Boolean, loud: List<PFilter>, graphicMaxDb: Float = 0f): Float {
        var peak = if (parametric) 0.0 else graphicMaxDb.toDouble()
        val extra = if (parametric) 0.0 else graphicMaxDb.toDouble()
        for (i in 0..160) {
            val f = 20.0 * 1000.0.pow(i / 160.0)
            for (ch in 0..1) peak = max(peak, totalDb(s, f, ch, parametric, loud) + extra)
        }
        return peak.coerceAtLeast(0.0).toFloat()
    }

    /**
     * Anteil des Boosts (dB), der erst nach dem Spitzenschutz dazukommt. Mit Androids Original-Code
     * simuliert: So bleiben Spitzen bei jedem Boost unter 0 dB, ohne dass lauter Ton unnötig leiser wird.
     */
    fun boostMakeup(boost: Float): Float = (5.5f - 0.4f * boost).coerceAtLeast(1f)

    /** Verstärkung je Band für Kanal [ch]. */
    fun bandGains(s: EqState, cut: FloatArray, ch: Int, parametric: Boolean, loud: List<PFilter>): FloatArray {
        val c = centers(cut)
        return FloatArray(cut.size) { i -> totalDb(s, c[i], ch, parametric, loud).toFloat().coerceIn(-30f, 30f) }
    }
}

/**
 * Auswertung des Hörtests.
 *
 * Gemessen wird die Hörschwelle je Frequenz und Ohr (in dBFS, über die eigenen Kopfhörer).
 * Davon wird die normale Hörschwelle (ISO 226) abgezogen; als Bezug dient der Median aller Werte,
 * damit nur die Unterschiede zwischen Frequenzen und Ohren zählen – nicht die absolute Lautstärke.
 * Ausgeglichen wird nach der „Halbe-Verstärkung-Regel“ aus der Hörgeräteanpassung,
 * begrenzt auf −6 … +12 dB.
 */
object HearingFit {
    val FREQS = floatArrayOf(1000f, 2000f, 3000f, 4000f, 6000f, 8000f, 500f, 250f, 125f)

    /** Normale Ruhehörschwelle nach ISO 226:2003 (dB SPL), für die Testfrequenzen. */
    private val normal = mapOf(
        125f to 22.1f, 250f to 11.4f, 500f to 4.4f, 1000f to 2.4f, 2000f to -1.3f,
        3000f to -5.5f, 4000f to -5.4f, 6000f to 4.3f, 8000f to 12.6f,
    )

    /** Abweichung je Frequenz/Ohr in dB (positiv = schlechter als der eigene Durchschnitt). */
    fun deviations(left: Map<Float, Float>, right: Map<Float, Float>): Pair<Map<Float, Float>, Map<Float, Float>> {
        fun rel(m: Map<Float, Float>) = m.mapValues { (f, t) -> t - (normal[f] ?: 0f) }
        val l = rel(left); val r = rel(right)
        val all = (l.values + r.values).sorted()
        if (all.isEmpty()) return l to r
        val median = if (all.size % 2 == 1) all[all.size / 2] else (all[all.size / 2 - 1] + all[all.size / 2]) / 2
        return l.mapValues { it.value - median } to r.mapValues { it.value - median }
    }

    /** Korrekturfilter je Ohr, so angepasst, dass die Summe der Glockenfilter den Zielwerten folgt. */
    fun correction(left: Map<Float, Float>, right: Map<Float, Float>): List<PFilter> {
        val (dl, dr) = deviations(left, right)
        return fitEar(dl, CH_LEFT) + fitEar(dr, CH_RIGHT)
    }

    private fun fitEar(dev: Map<Float, Float>, channel: Int): List<PFilter> {
        val allFreqs = dev.keys.sorted()
        if (allFreqs.isEmpty()) return emptyList()
        val targetOf = allFreqs.associateWith { (dev.getValue(it) * 0.5f).coerceIn(-6f, 12f) }

        // Überlappende Glocken addieren sich – Verstärkungen schrittweise nachführen,
        // bis die Summe an allen Messpunkten dem Ziel entspricht.
        fun fit(freqs: List<Float>, start: List<Float>): List<Float> {
            val gains = start.toMutableList()
            repeat(12) {
                val fl = freqs.mapIndexed { i, f -> peak(f, gains[i], channel) }
                for (i in freqs.indices) {
                    val actual = fl.sumOf { ParamEq.filterDb(it, freqs[i].toDouble()) }.toFloat()
                    gains[i] = (gains[i] + (targetOf.getValue(freqs[i]) - actual) * 0.8f).coerceIn(-9f, 15f)
                }
            }
            return gains
        }

        val first = fit(allFreqs, allFreqs.map { targetOf.getValue(it) })
        // Unbedeutende Filter weglassen und den Rest noch einmal genau einpassen
        val kept = allFreqs.filterIndexed { i, _ -> abs(first[i]) >= 0.3f }
        if (kept.isEmpty()) return emptyList()
        val gains = fit(kept, kept.map { f -> first[allFreqs.indexOf(f)] })
        return kept.mapIndexed { i, f -> peak(f, (gains[i] * 10).roundToInt() / 10f, channel) }
    }

    private fun peak(f: Float, gain: Float, channel: Int) =
        PFilter(FilterType.PEAK, f, gain, if (f <= 125f) 1.0f else 1.4f, true, channel)
}
