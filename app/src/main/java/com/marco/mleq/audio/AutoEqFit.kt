package com.marco.mleq.audio

import android.content.Context
import com.marco.mleq.util.AppLog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Target (curve di riferimento) tra cui scegliere nella pagina AutoEQ: Harman, oratory1990, campo
 * diffuso ecc. Le curve vengono dal repository AutoEq (Jaakko Pasanen, licenza MIT), normalizzate a
 * 0 dB a 1 kHz e incluse nell'app (assets/autoeq-targets.txt.gz).
 */
object AutoEqTargets {
    class Target(val key: String, val label: String, val values: FloatArray)
    class Data(val grid: FloatArray, val targets: List<Target>)

    /** Chiave del target del laboratorio che ha misurato la cuffia (predefinito di AutoEQ). */
    const val LAB = ""
    const val FLAT = "flat"
    const val LAB_LABEL = "Target del laboratorio (predefinito AutoEQ)"
    const val FLAT_LABEL = "Flat"

    @Volatile private var cache: Data? = null

    fun parse(lines: Sequence<String>): Data {
        var grid = FloatArray(0)
        val list = ArrayList<Target>()
        for (l in lines) {
            val p = l.split('\t')
            if (l.startsWith("#freq")) {
                if (p.size >= 2) grid = p[1].split(',').map { it.toFloat() }.toFloatArray()
                continue
            }
            if (p.size < 3) continue
            val v = p[2].split(',').map { it.toFloat() }.toFloatArray()
            if (v.size == grid.size) list.add(Target(p[0], p[1], v))
        }
        return Data(grid, list)
    }

    fun load(ctx: Context): Data {
        cache?.let { return it }
        val d = try {
            GZIPInputStream(ctx.assets.open("autoeq-targets.txt.gz")).bufferedReader().useLines { parse(it) }
        } catch (e: Exception) {
            AppLog.w("AutoEQ", "Target inclusi non leggibili", e)
            Data(FloatArray(0), emptyList())
        }
        cache = d
        return d
    }

    /** Voci della tendina (chiave, etichetta): laboratorio, Flat, poi i target inclusi. */
    fun options(d: Data): List<Pair<String, String>> =
        listOf(LAB to LAB_LABEL, FLAT to FLAT_LABEL) + d.targets.map { it.key to it.label }

    fun label(d: Data, key: String): String = options(d).firstOrNull { it.first == key }?.second ?: LAB_LABEL
}

/** Misura di una cuffia dal file CSV di AutoEq: curva grezza, smussata e target del laboratorio. */
class Measurement(val freq: FloatArray, val raw: FloatArray, val smoothed: FloatArray, val target: FloatArray)

object AutoEqMeasure {
    private const val RAW = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"

    fun parse(csv: String): Measurement? {
        val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.size < 50) return null
        val head = lines[0].split(',').map { it.trim() }
        val fi = head.indexOf("frequency")
        val ri = head.indexOf("raw")
        val ti = head.indexOf("target")
        val si = head.indexOf("smoothed").let { if (it < 0) ri else it }
        if (fi < 0 || ri < 0 || ti < 0) return null
        val need = max(max(fi, ri), max(ti, si))
        val f = FloatArray(lines.size - 1)
        val raw = FloatArray(lines.size - 1)
        val sm = FloatArray(lines.size - 1)
        val tg = FloatArray(lines.size - 1)
        var k = 0
        for (i in 1 until lines.size) {
            val p = lines[i].split(',')
            if (p.size <= need) continue
            val a = p[fi].toFloatOrNull() ?: continue
            val b = p[ri].toFloatOrNull() ?: continue
            val c = p[si].toFloatOrNull() ?: continue
            val d = p[ti].toFloatOrNull() ?: continue
            f[k] = a; raw[k] = b; sm[k] = c; tg[k] = d
            k++
        }
        if (k < 50) return null
        return Measurement(f.copyOf(k), raw.copyOf(k), sm.copyOf(k), tg.copyOf(k))
    }

    /** Misura già scaricata, altrimenti la scarica da GitHub e la tiene in memoria. Null se non disponibile. */
    fun load(ctx: Context, name: String, source: String, rig: String): Measurement? {
        if (name.isBlank() || source.isBlank() || rig.isBlank()) return null
        val dir = File(ctx.filesDir, "aeq_meas").apply { mkdirs() }
        val file = File(dir, Integer.toHexString("$source|$rig|$name".hashCode()) + ".csv")
        if (file.exists()) {
            try { parse(file.readText())?.let { return it } } catch (_: Exception) { }
        }
        return try {
            val path = (listOf(source) + rig.split('/') + listOf(name, "$name.csv"))
                .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val text = download(RAW + path)
            val m = parse(text)
            if (m != null) file.writeText(text)
            m
        } catch (e: Exception) {
            AppLog.w("AutoEQ", "Misura di $name non scaricata", e)
            null
        }
    }

    private fun download(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("User-Agent", "MLEqualizer (Android)")
        }
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}

/**
 * Calcolo dell'AutoEQ: dalla misura e dal target si ricava la correzione desiderata e la si
 * approssima con pochi filtri (uno scaffale dei bassi e delle campane), come fa AutoEq.
 *
 * Il target scelto si applica come differenza rispetto al target Harman del laboratorio: il
 * riferimento è il target incluso più simile a quello del file di misura. Bassi e Inclinazione si
 * sommano al target (scaffale a 105 Hz con Q 0,7 e pendenza in dB per ottava attorno a 1 kHz).
 */
object AutoEqFit {
    /** Punti della griglia di calcolo: da 20 Hz a 20 kHz, equidistanti in scala logaritmica. */
    const val N = 200
    val grid = DoubleArray(N) { 20.0 * 1000.0.pow(it / (N - 1.0)) }

    /** Sopra i 10 kHz la misura è meno affidabile: il peso scende fino a 0,35 a 20 kHz. */
    private val weight = DoubleArray(N) {
        val f = grid[it]
        if (f <= 10000.0) 1.0 else (1.0 - 0.65 * ln(f / 10000.0) / ln(2.0)).coerceAtLeast(0.2)
    }

    private const val SIXTH = 1.122462048309373 // 2^(1/6): finestra di un terzo d'ottava
    private const val PENALTY = 0.04            // contro filtri enormi che si annullano a vicenda

    class Analysis(val raw: DoubleArray, val smoothed: DoubleArray, val target: DoubleArray, val desired: DoubleArray)
    class Result(val bands: List<PeqBand>, val preampDb: Float, val response: DoubleArray)

    /** Porta una curva sulla griglia di calcolo (interpolazione lineare in dB su frequenza logaritmica). */
    fun resample(freq: FloatArray, v: FloatArray, at: DoubleArray = grid): DoubleArray {
        val out = DoubleArray(at.size)
        var j = 0
        for (i in at.indices) {
            val x = at[i]
            if (x <= freq[0]) { out[i] = v[0].toDouble(); continue }
            if (x >= freq[freq.size - 1]) { out[i] = v[v.size - 1].toDouble(); continue }
            while (j < freq.size - 2 && freq[j + 1] < x) j++
            val f0 = freq[j].toDouble()
            val f1 = freq[j + 1].toDouble()
            val t = ln(x / f0) / ln(f1 / f0)
            out[i] = v[j] + (v[j + 1] - v[j]) * t
        }
        return out
    }

    private fun bassShelf(f: Double, db: Float): Double =
        if (db == 0f) 0.0 else DspSettings.filterDb("LS", 105f, db, 0.7f, f.toFloat()).toDouble()

    /** Misura + target scelto + ritocchi -> curve sulla griglia e correzione desiderata. */
    fun analyze(m: Measurement, targets: AutoEqTargets.Data, key: String, bassDb: Float, tiltDbOct: Float): Analysis {
        val raw = resample(m.freq, m.raw)
        val sm = resample(m.freq, m.smoothed)
        val lab = resample(m.freq, m.target)
        val target = lab.copyOf()
        val sel: DoubleArray? = when (key) {
            AutoEqTargets.LAB -> null
            AutoEqTargets.FLAT -> DoubleArray(N)
            else -> targets.targets.firstOrNull { it.key == key }?.let { resample(targets.grid, it.values) }
        }
        if (sel != null) {
            // riferimento: il target incluso che differisce meno (a meno di una costante) da quello del laboratorio
            var best: DoubleArray? = null
            var bestVar = Double.MAX_VALUE
            for (t in targets.targets) {
                val c = resample(targets.grid, t.values)
                var mean = 0.0
                for (i in 0 until N) mean += lab[i] - c[i]
                mean /= N
                var v = 0.0
                for (i in 0 until N) { val d = lab[i] - c[i] - mean; v += d * d }
                if (v < bestVar) { bestVar = v; best = c }
            }
            best?.let { ref -> for (i in 0 until N) target[i] += sel[i] - ref[i] }
        }
        for (i in 0 until N) target[i] += bassShelf(grid[i], bassDb) + tiltDbOct * ln(grid[i] / 1000.0) / ln(2.0)
        val boost = 6.0 + max(0f, bassDb)
        val desired = DoubleArray(N) { (-(sm[it] - target[it])).coerceIn(-12.0, boost) }
        return Analysis(raw, sm, target, desired)
    }

    // ---------------------------------------------------------------- filtri

    private class F(val type: Int, val f: Double, val g: Double, val q: Double)

    /** Modulo in dB del prototipo analogico di una campana o di uno shelf, sulla griglia. */
    private fun resp(t: Int, f0: Double, g: Double, q0: Double, out: DoubleArray) {
        val a = 10.0.pow(g / 40.0)
        val q = max(q0, 0.05)
        val sa = sqrt(a)
        for (i in 0 until N) {
            val x = grid[i] / f0
            val m = when (t) {
                PeqBand.LS -> { val rq = sa / q * x; a * hypot(a - x * x, rq) / hypot(1 - a * x * x, rq) }
                PeqBand.HS -> { val rq = sa / q * x; a * hypot(1 - a * x * x, rq) / hypot(a - x * x, rq) }
                else -> { val re = 1 - x * x; hypot(re, x * a / q) / hypot(re, x / (a * q)) }
            }
            out[i] = 20.0 * log10(m)
        }
    }

    private fun limit(t: Int, f: Double, g: Double, q: Double): F =
        if (t == PeqBand.LS) F(t, f.coerceIn(20.0, 400.0), g.coerceIn(-12.0, 12.0), q.coerceIn(0.4, 1.2))
        else F(t, f.coerceIn(20.0, 16000.0), g.coerceIn(-10.0, 10.0), q.coerceIn(0.5, 5.0))

    private fun total(fl: List<F>): DoubleArray {
        val r = DoubleArray(N)
        val tmp = DoubleArray(N)
        for (x in fl) {
            resp(x.type, x.f, x.g, x.q, tmp)
            for (i in 0 until N) r[i] += tmp[i]
        }
        return r
    }

    /** Curva totale di un elenco di filtri (solo campane e shelf) sulla griglia; non include il preamp. */
    fun response(bands: List<PeqBand>): DoubleArray {
        val fl = bands.filter { it.on && (it.type == PeqBand.PK || it.type == PeqBand.LS || it.type == PeqBand.HS) }
            .map { F(it.type, it.freq.toDouble(), it.gain.toDouble(), it.q.toDouble()) }
        return total(fl)
    }

    private fun cost(r: DoubleArray, d: DoubleArray, pen: Double): Double {
        var c = 0.0
        for (i in 0 until N) { val e = r[i] - d[i]; c += weight[i] * e * e }
        return c + pen
    }

    private fun penalty(fl: List<F>, skip: Int, g: Double): Double {
        var s = g * g
        for (i in fl.indices) if (i != skip) s += fl[i].g * fl[i].g
        return PENALTY * s
    }

    /** Ricerca locale: sposta frequenza, guadagno e Q di ogni filtro finché l'errore scende. */
    private fun refine(fl: MutableList<F>, d: DoubleArray, passes: Int) {
        val cur = total(fl)
        var c = cost(cur, d, penalty(fl, -1, 0.0))
        var sf = 0.12
        var sg = 1.0
        var sq = 0.25
        val old = DoubleArray(N)
        val new = DoubleArray(N)
        val nr = DoubleArray(N)
        for (p in 0 until passes) {
            var improved = false
            for (i in fl.indices) {
                for (k in 0 until 3) {
                    for (sgn in intArrayOf(1, -1)) {
                        val o = fl[i]
                        var f = o.f
                        var g = o.g
                        var q = o.q
                        when (k) {
                            0 -> f *= 2.0.pow(sgn * sf)
                            1 -> g += sgn * sg
                            else -> q *= exp(sgn * sq)
                        }
                        val n = limit(o.type, f, g, q)
                        if (n.f == o.f && n.g == o.g && n.q == o.q) continue
                        resp(o.type, o.f, o.g, o.q, old)
                        resp(n.type, n.f, n.g, n.q, new)
                        for (j in 0 until N) nr[j] = cur[j] - old[j] + new[j]
                        val nc = cost(nr, d, penalty(fl, i, n.g))
                        if (nc < c - 1e-9) {
                            fl[i] = n
                            for (j in 0 until N) cur[j] = nr[j]
                            c = nc
                            improved = true
                            break
                        }
                    }
                }
            }
            if (!improved) {
                sf /= 2; sg /= 2; sq /= 2
                if (sg < 0.02) break
            }
        }
    }

    /**
     * Approssima la correzione [desired] (dB sulla griglia) con uno scaffale dei bassi e [filters]-1
     * campane. Il preamp porta il picco della correzione a un po' sotto 0 dB, così non si va in clip.
     */
    fun fit(desired: DoubleArray, filters: Int = 10): Result {
        val fl = ArrayList<F>()
        var lowSum = 0.0
        var lowN = 0
        for (i in 0 until N) if (grid[i] < 80.0) { lowSum += desired[i]; lowN++ }
        fl.add(limit(PeqBand.LS, 105.0, if (lowN > 0) lowSum / lowN else 0.0, 0.7))
        refine(fl, desired, 30)
        for (step in 1 until filters) {
            val r = total(fl)
            for (i in 0 until N) r[i] = desired[i] - r[i]
            // errore residuo mediato su un terzo d'ottava: lì va la prossima campana
            var bi = -1
            var bs = 0.0
            var bv = 0.0
            for (i in 0 until N) {
                if (grid[i] < 40.0 || grid[i] > 14000.0) continue
                var sw = 0.0
                var s = 0.0
                for (j in 0 until N) {
                    if (grid[j] > grid[i] / SIXTH && grid[j] < grid[i] * SIXTH) { sw += weight[j]; s += weight[j] * r[j] }
                }
                val sm = if (sw > 0.0) s / sw else 0.0
                val sc = abs(sm) * weight[i]
                if (sc > bs) { bs = sc; bi = i; bv = sm }
            }
            if (bi < 0) break
            fl.add(limit(PeqBand.PK, grid[bi], bv, 1.5))
            refine(fl, desired, 40)
        }
        refine(fl, desired, 200)
        val sorted = fl.filter { abs(it.g) >= 0.05 }.sortedBy { it.f }
        val resp = total(sorted)
        var peak = 0.0
        for (v in resp) if (v > peak) peak = v
        val pre = (-(peak + 0.3)).coerceIn(-30.0, 0.0)
        val bands = sorted.map {
            PeqBand(
                true, it.type,
                (Math.round(it.f * 10.0) / 10.0).toFloat(),
                (Math.round(it.g * 100.0) / 100.0).toFloat(),
                (Math.round(it.q * 100.0) / 100.0).toFloat(),
            )
        }
        return Result(bands, pre.toFloat(), resp)
    }
}
