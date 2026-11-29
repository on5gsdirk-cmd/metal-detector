package be.on5gs.pidetector.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Synthetisch bultrugwalvis-gezang voor het Muntenshuppers-thema.
 *
 * Opbouw zoals echte walvissenzang: korte "eenheden" (kreun, roep, hoge kreet,
 * knor, glijtoon) vormen een frase; een frase wordt een paar keer herhaald
 * (een thema) en verandert dan geleidelijk. Elke eenheid is een harmonisch rijke
 * stem met een glijdende toonhoogte en vibrato, gefilterd door twee bewegende
 * formanten (klinkerachtige klankkleur), met wat ademruis. Daarna een grote
 * galm (Schroeder: 4 kamfilters + 2 all-pass) en zacht zeeruis-bed.
 */
internal class WhaleSong(private val sr: Int, private val rnd: Random) {

    private enum class Kind { MOAN, WHOOP, CRY, GRUNT, DOWNSWEEP }

    private class Unit(
        val kind: Kind,
        val dur: Float,
        val f0: Float,
        val f1: Float,
        val bend: Float,        // boog in de toonhoogte (+ omhoog, - omlaag), fractie van f0
        val vibRate: Float,
        val vibDepth: Float,
        val growlRate: Float,
        val growl: Float,       // 0..1 amplitudemodulatie ("knorren")
        val formA0: Float, val formA1: Float,
        val formB0: Float, val formB1: Float,
        val bright: Float,      // 0..1 hoeveel boventonen
        val gap: Float,
    )

    private val dt = 1f / sr

    // --- zang-structuur ---
    private var theme: MutableList<Unit> = newTheme()
    private var unitIdx = 0
    private var repsLeft = 2 + rnd.nextInt(3)
    private var t = 0f
    private var inGap = false
    // kleine variatie per herhaling, zoals een echte walvis nooit exact herhaalt
    private var jitP = 1f
    private var jitD = 1f

    // --- stem ---
    private var phase = 0.0
    private var vibPhase = 0.0
    private var growlPhase = 0.0
    private var env = 0f
    private var pitchMul = 1f
    private val bpA = Svf()
    private val bpB = Svf()
    private val breath = Svf()

    // --- galm ---
    private val combs = intArrayOf(1557, 1617, 1491, 1422).map { Comb((it * 2.3f * sr / 44100f).toInt()) }
    private val allpasses = intArrayOf(556, 341).map { AllPass((it * 1.7f * sr / 44100f).toInt()) }
    private var wetLp = 0f

    // --- zee ---
    private var sea1 = 0f
    private var sea2 = 0f
    private var swell = 0.0

    private var fade = 0f
    /** Nog hoorbaar (ook de galm-staart na het uitschakelen). */
    val audible: Boolean get() = fade > 0.0005f

    // ------------------------------------------------------------------

    private fun r(a: Float, b: Float) = a + rnd.nextFloat() * (b - a)

    private fun newUnit(): Unit {
        val kind = when (rnd.nextInt(10)) {
            0, 1, 2 -> Kind.MOAN
            3, 4 -> Kind.WHOOP
            5, 6 -> Kind.CRY
            7 -> Kind.GRUNT
            else -> Kind.DOWNSWEEP
        }
        return when (kind) {
            Kind.MOAN -> { val f = r(85f, 210f); Unit(kind, r(1.6f, 3.6f), f, f * r(0.75f, 1.35f), r(-0.15f, 0.25f),
                r(3.5f, 5.5f), r(0.004f, 0.012f), r(20f, 35f), r(0f, 0.2f), r(320f, 480f), r(380f, 600f), r(800f, 1000f), r(900f, 1250f), r(0.5f, 0.8f), r(0.4f, 1.2f)) }
            Kind.WHOOP -> { val f = r(140f, 280f); Unit(kind, r(0.5f, 1.2f), f, f * r(2.2f, 3.4f), r(0f, 0.2f),
                r(5f, 7f), r(0.003f, 0.008f), 30f, 0f, r(450f, 650f), r(700f, 900f), r(1100f, 1400f), r(1500f, 1900f), r(0.6f, 0.9f), r(0.3f, 0.9f)) }
            Kind.CRY -> { val f = r(480f, 900f); Unit(kind, r(0.8f, 2.2f), f, f * r(0.85f, 1.2f), r(-0.1f, 0.15f),
                r(6f, 8.5f), r(0.015f, 0.03f), 30f, 0f, r(900f, 1200f), r(1000f, 1300f), r(2000f, 2400f), r(2100f, 2700f), r(0.3f, 0.6f), r(0.5f, 1.4f)) }
            Kind.GRUNT -> { val f = r(45f, 85f); Unit(kind, r(0.25f, 0.6f), f, f * r(0.8f, 1.1f), 0f,
                3f, 0.002f, r(22f, 40f), r(0.6f, 0.9f), r(250f, 350f), r(250f, 350f), r(700f, 850f), r(700f, 850f), r(0.8f, 1f), r(0.15f, 0.5f)) }
            Kind.DOWNSWEEP -> { val f = r(550f, 900f); Unit(kind, r(0.7f, 1.6f), f, f * r(0.22f, 0.4f), r(0.05f, 0.2f),
                r(4f, 6f), r(0.005f, 0.01f), 30f, r(0f, 0.15f), r(800f, 1000f), r(350f, 500f), r(1800f, 2200f), r(900f, 1100f), r(0.5f, 0.8f), r(0.4f, 1.3f)) }
        }
    }

    private fun newTheme(): MutableList<Unit> = MutableList(3 + rnd.nextInt(4)) { newUnit() }

    private fun nextUnit() {
        jitP = r(0.94f, 1.06f)
        jitD = r(0.85f, 1.15f)
        unitIdx++
        if (unitIdx >= theme.size) {
            unitIdx = 0
            repsLeft--
            if (repsLeft <= 0) {
                // thema verandert geleidelijk: ongeveer de helft van de eenheden wordt nieuw
                theme = theme.map { if (rnd.nextFloat() < 0.5f) newUnit() else it }.toMutableList()
                repsLeft = 2 + rnd.nextInt(3)
                // af en toe een langere adempauze tussen thema's
                t = -r(1.5f, 4f)
            }
        }
    }

    // ------------------------------------------------------------------

    fun next(active: Boolean, level: Float): Float {
        fade += ((if (active) 1f else 0f) - fade) * (dt / 1.2f)
        if (!active && fade < 0.0005f) return 0f

        val u = theme[unitIdx]
        t += dt
        val dur = u.dur * jitD
        if (!inGap && t >= dur) { inGap = true; t = 0f }
        else if (inGap && t >= u.gap * (1f - 0.5f * level)) { inGap = false; t = 0f; nextUnit() }

        val x = if (inGap || t < 0f) 1f else (t / dur).coerceIn(0f, 1f)
        // omhullende: zachte aanzet en uitsterven
        val envTarget = if (inGap || t < 0f) 0f else {
            val a = min(1f, x / 0.12f)
            val rl = min(1f, (1f - x) / 0.25f)
            sqrt(a * rl)
        }
        env += (envTarget - env) * (dt / 0.03f)

        // toonhoogte: glijden + boog + vibrato, walvis "reageert" op het signaal
        pitchMul += ((1f + 0.3f * level) - pitchMul) * (dt / 0.4f)
        val glide = x * x * (3f - 2f * x)
        var f = u.f0 + (u.f1 - u.f0) * glide + u.f0 * u.bend * sin(PI * x).toFloat()
        vibPhase += 2.0 * PI * u.vibRate * dt
        f *= jitP * pitchMul * (1f + u.vibDepth * sin(vibPhase).toFloat())
        phase += 2.0 * PI * f * dt
        if (phase > 2.0 * PI) phase -= 2.0 * PI

        // harmonische bron via recursie sin((n+1)x) = 2cos(x)sin(nx) - sin((n-1)x)
        val nh = min(16, floor(3800f / f).toInt()).coerceAtLeast(1)
        val c2 = 2.0 * cos(phase)
        var sPrev = 0.0
        var sCur = sin(phase)
        var src = 0.0
        var w = 1.0
        val tilt = 0.55 + 0.4 * (1.0 - u.bright)   // amplitudeval per harmonische
        for (h in 1..nh) {
            src += sCur * w
            val sNext = c2 * sCur - sPrev
            sPrev = sCur; sCur = sNext
            w *= tilt.coerceAtMost(0.95) * (1.0 + 0.15 / h)
        }
        var voice = (src * 0.35).toFloat()

        // knorren (amplitudemodulatie)
        growlPhase += 2.0 * PI * u.growlRate * dt
        voice *= 1f - u.growl + u.growl * (0.5f + 0.5f * sin(growlPhase).toFloat())

        // formanten (klinkerkleur) die meebewegen tijdens de eenheid
        val fa = u.formA0 + (u.formA1 - u.formA0) * x
        val fb = u.formB0 + (u.formB1 - u.formB0) * x
        val shaped = bpA.bandpass(voice, fa, 0.22f, sr) * 1.0f + bpB.bandpass(voice, fb, 0.25f, sr) * 0.55f
        var dry = (shaped * 0.8f + voice * 0.18f) * env

        // ademruis rond de eerste formant
        val white = rnd.nextFloat() * 2f - 1f
        dry += breath.bandpass(white, fa * 1.4f, 0.5f, sr) * 0.07f * env

        // galm: parallelle kamfilters, dan all-pass in serie
        val inRev = dry * 0.28f
        var wet = 0f
        for (cmb in combs) wet += cmb.process(inRev)
        for (ap in allpasses) wet = ap.process(wet)
        wetLp += (wet - wetLp) * 0.35f            // dof, zoals onder water

        // zee: trage deining van laagdoorlaat-ruis
        swell += 2.0 * PI * 0.07 * dt
        sea1 += (white - sea1) * 0.015f
        sea2 += (sea1 - sea2) * 0.015f
        val sea = sea2 * 2.2f * (0.55f + 0.45f * sin(swell).toFloat())

        val out = dry * 0.5f + wetLp * 1.1f + sea
        return out * fade * GAIN
    }

    private companion object {
        /** Gemeten: ruwe piek ~6-12, rms ~1,2 -> rms ~0,12, pieken zacht begrensd. */
        const val GAIN = 0.10f
    }

    // ---------------- bouwstenen ----------------

    /** Chamberlin state-variable filter. */
    private class Svf {
        private var low = 0f
        private var band = 0f
        fun bandpass(x: Float, fc: Float, damp: Float, sr: Int): Float {
            val f = (2.0 * sin(PI * min(fc, sr * 0.2f) / sr)).toFloat()
            low += f * band
            val high = x - low - damp * band
            band += f * high
            return band
        }
    }

    private class Comb(size: Int) {
        private val buf = FloatArray(size.coerceAtLeast(1))
        private var i = 0
        private var store = 0f
        fun process(x: Float): Float {
            val y = buf[i]
            store = y * 0.62f + store * 0.38f      // demping van hoge tonen in de staart
            buf[i] = x + store * 0.86f
            i = if (i + 1 == buf.size) 0 else i + 1
            return y
        }
    }

    private class AllPass(size: Int) {
        private val buf = FloatArray(size.coerceAtLeast(1))
        private var i = 0
        fun process(x: Float): Float {
            val b = buf[i]
            val y = -x + b
            buf[i] = x + b * 0.5f
            i = if (i + 1 == buf.size) 0 else i + 1
            return y
        }
    }
}
