package com.marco.mleq.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AutoEqFitTest {
    private val known = listOf(
        PeqBand(true, PeqBand.LS, 105f, 5f, 0.7f),
        PeqBand(true, PeqBand.PK, 1000f, 4f, 1.2f),
        PeqBand(true, PeqBand.PK, 4000f, -3f, 2f),
    )

    @Test
    fun fitApproximatesAKnownCurve() {
        val desired = AutoEqFit.response(known)
        val r = AutoEqFit.fit(desired)
        assertTrue(r.bands.size in 1..10)
        var worst = 0.0
        for (i in desired.indices) worst = maxOf(worst, abs(r.response[i] - desired[i]))
        assertTrue("errore massimo $worst dB", worst < 1.5)
        assertTrue(r.preampDb <= 0f)
    }

    @Test
    fun preampKeepsTheCorrectionBelowZero() {
        val r = AutoEqFit.fit(AutoEqFit.response(known))
        val peak = r.response.max()
        assertTrue(peak + r.preampDb < 0.0)
    }

    @Test
    fun measurementParsesTheAutoEqCsv() {
        val sb = StringBuilder("frequency,raw,smoothed,error,error_smoothed,equalization,parametric_eq,fixed_band_eq,equalized_raw,equalized_smoothed,target\n")
        for (i in 0 until 60) sb.append("${20 + i * 100}.0,1.0,2.0,0,0,0,0,0,0,0,3.0\n")
        val m = AutoEqMeasure.parse(sb.toString())
        assertTrue(m != null)
        assertEquals(60, m!!.freq.size)
        assertEquals(2.0f, m.smoothed[5], 0.001f)
        assertEquals(3.0f, m.target[5], 0.001f)
        assertFalse(AutoEqMeasure.parse("frequency,raw\n1,2\n") != null)
    }

    @Test
    fun otherTargetsChangeTheDesiredCurve() {
        val grid = floatArrayOf(20f, 1000f, 20000f)
        val data = AutoEqTargets.Data(
            grid,
            listOf(
                AutoEqTargets.Target("a", "A", floatArrayOf(4f, 0f, -4f)),
                AutoEqTargets.Target("b", "B", floatArrayOf(8f, 0f, -8f)),
            ),
        )
        val freq = FloatArray(60) { 20f * Math.pow(1000.0, it / 59.0).toFloat() }
        val m = Measurement(freq, FloatArray(60), FloatArray(60), FloatArray(60) { i ->
            // il target del laboratorio coincide con "a"
            AutoEqFit.resample(grid, floatArrayOf(4f, 0f, -4f), doubleArrayOf(freq[i].toDouble()))[0].toFloat()
        })
        val lab = AutoEqFit.analyze(m, data, AutoEqTargets.LAB, 0f, 0f)
        val b = AutoEqFit.analyze(m, data, "b", 0f, 0f)
        // con "b" il basso è più alto: la correzione desiderata cala (misura piatta, target più alto = più boost)
        assertTrue(b.target[0] > lab.target[0])
        assertTrue(b.target[AutoEqFit.N - 1] < lab.target[AutoEqFit.N - 1])
        val bass = AutoEqFit.analyze(m, data, AutoEqTargets.LAB, 6f, 0f)
        assertTrue(bass.target[0] > lab.target[0] + 3.0)
    }

    @Test
    fun targetsAssetFormatParses() {
        val d = AutoEqTargets.parse(sequenceOf("#freq\t20,1000,20000", "x\tEtichetta\t1.0,0.0,-1.0"))
        assertEquals(3, d.grid.size)
        assertEquals("Etichetta", d.targets[0].label)
        assertEquals("Flat", AutoEqTargets.label(d, AutoEqTargets.FLAT))
    }

    @Test
    fun autoEqSettingsPersistAndOnlySafeModulesStayOn() {
        val s = DspSettings(
            master = true, autoEqOn = true, autoEqName = "Cuffia", aeqSource = "oratory1990", aeqRig = "over-ear",
            aeqTarget = "harman-oe-2018", aeqBass = 3f, aeqTilt = -0.5f, aeqBands = known, aeqPre = -4f,
            tone = true, bassDb = 5f, loudness = true, clarity = true, dvc = true, limiter = true,
        )
        val back = DspSettings.fromJson(s.toJson().toString())
        assertTrue(back.autoEqOn)
        assertEquals("oratory1990", back.aeqSource)
        assertEquals("harman-oe-2018", back.aeqTarget)
        assertEquals(3f, back.aeqBass, 0.001f)
        assertEquals(known, back.aeqBands)
        val n = s.toNative()
        assertTrue(n.contains("peq=1;"))
        assertTrue(n.contains("eq=0;"))
        assertTrue(n.contains("bass=0.0000;"))
        assertTrue(n.contains("loud=0;"))
        assertTrue(n.contains("clarity=0;"))
        assertTrue(n.contains("dvc=1;"))
        assertTrue(n.contains("lim=1;"))
    }

    @Test
    fun oldAutoEqModeMovesToTheAutoEqCard() {
        val old = DspSettings(master = true, eq = true, eqMode = DspSettings.EQ_AUTOEQ, autoEqName = "Cuffia", peqPreamp = -3f, peq = known)
        val json = old.toJson()
        for (k in listOf("aeqOn", "aeqSrc", "aeqRig", "aeqTarget", "aeqBass", "aeqTilt", "aeqPeq", "aeqPreamp")) json.remove(k)
        val back = DspSettings.fromJson(json.toString())
        assertTrue(back.autoEqOn)
        assertFalse(back.eq)
        assertEquals(DspSettings.EQ_PARAMETRIC, back.eqMode)
        assertEquals(known, back.aeqBands)
        assertEquals(-3f, back.aeqPre, 0.001f)
    }
}
