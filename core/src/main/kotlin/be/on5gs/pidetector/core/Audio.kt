package be.on5gs.pidetector.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

enum class ToneMode { VCO, BEEP }

@Serializable
data class AudioSettings(
    val mode: ToneMode = ToneMode.VCO,
    val minHz: Float = 200f,
    val maxHz: Float = 2000f,
    /** Lage brom in rust zodat je hoort dat de detector werkt. */
    val thresholdHum: Boolean = true,
    /** Piepmodus: drempel op het meterniveau (0..1). */
    val beepThreshold: Float = 0.10f,
    /** Toonhoogte volgt de doel-indicator i.p.v. de signaalsterkte. */
    val pitchFromTarget: Boolean = false,
    val volume: Float = 0.7f,
    val muted: Boolean = false,
    /** Muntenshuppers: volume van het walvisgezang t.o.v. de detectortoon. */
    val whaleVolume: Float = 0.6f,
) {
    companion object {
        val HZ_RANGE = 50f..4000f
    }
}

/** Wat de synthesizer moet weergeven; wordt vanuit de UI/meetlus gezet. */
data class SoundControl(
    val active: Boolean = false,
    val level: Float = 0f,
    val ratio: Float? = null,
    val targetPresent: Boolean = false,
    /** Muntenshuppers-thema: walvisgezang als achtergrond. */
    val funMode: Boolean = false,
)

/** Berekening van toonhoogte en piepsnelheid (los getest). */
object ToneMapping {
    fun vcoHz(level: Float, s: AudioSettings): Float {
        val l = level.coerceIn(0f, 1f).pow(0.7f)
        return s.minHz + (s.maxHz - s.minHz) * l
    }

    /** Laag = traag/groot, hoog = snel/klein. */
    fun targetHz(ratio: Float, s: AudioSettings): Float =
        s.maxHz - (s.maxHz - s.minHz) * ratio.coerceIn(0f, 1f)

    /** Piepjes per seconde: 2 net boven de drempel tot 20 bij vol signaal. */
    fun beepRate(level: Float, s: AudioSettings): Float {
        if (level < s.beepThreshold) return 0f
        val x = ((level - s.beepThreshold) / max(1e-3f, 1f - s.beepThreshold)).coerceIn(0f, 1f)
        return 2f + 18f * x
    }
}

/**
 * Continu gegenereerd geluid (geen afspeelbestanden), fase-continu zodat
 * toonwissels niet klikken. Niet thread-safe behalve [control] en [settings],
 * die als geheel vervangen worden (volatile).
 */
class SoundGenerator(private val sampleRate: Int = 44100, seed: Int = 1) {
    @Volatile var settings = AudioSettings()
    @Volatile var control = SoundControl()

    private val dt = 1f / sampleRate
    private var phase = 0.0
    private var curHz = 200f
    private var curAmp = 0f
    private var beepPhase = 0f
    private var master = 0f

    private val whale = WhaleSong(sampleRate, Random(seed))

    /** Vult [out] met 16-bit mono samples. */
    fun render(out: ShortArray, n: Int = out.size) {
        val s = settings
        val c = control
        val fun_ = c.funMode

        // doelwaarden
        var targetHz: Float
        var targetAmp: Float
        val level = c.level.coerceIn(0f, 1f)
        when (s.mode) {
            ToneMode.VCO -> {
                targetHz = if (s.pitchFromTarget && c.ratio != null) ToneMapping.targetHz(c.ratio, s)
                           else ToneMapping.vcoHz(level, s)
                targetAmp = if (s.thresholdHum) 0.12f + 0.88f * level else min(1f, level * 3f)
                if (s.thresholdHum && level < 0.02f) targetHz = s.minHz * 0.5f // brom
            }
            ToneMode.BEEP -> {
                targetHz = if (s.pitchFromTarget && c.ratio != null) ToneMapping.targetHz(c.ratio, s)
                           else 0.5f * (s.minHz + s.maxHz)
                targetAmp = 1f
            }
        }
        if (!c.active) targetAmp = 0f
        val beepRate = ToneMapping.beepRate(level, s)

        val whaleGain = s.whaleVolume.coerceIn(0f, 1f)
        val masterTarget = if (s.muted) 0f else s.volume.coerceIn(0f, 1f)
        val smooth = 1f - exp(-dt / 0.010f)      // 10 ms voor toonhoogte/amplitude
        val beepEdge = 0.15f                       // fractie van de pieppriode voor flanken

        for (i in 0 until n) {
            curHz += (targetHz - curHz) * smooth
            curAmp += (targetAmp - curAmp) * smooth
            master += (masterTarget - master) * smooth

            phase += 2.0 * PI * curHz * dt
            if (phase > 2.0 * PI) phase -= 2.0 * PI
            // iets rijker dan een pure sinus, goed hoorbaar op een telefoonspeaker
            var tone = (sin(phase) * 0.8 + sin(2 * phase) * 0.15 + sin(3 * phase) * 0.05).toFloat()

            if (s.mode == ToneMode.BEEP) {
                var gate = 0f
                if (beepRate > 0f) {
                    beepPhase += beepRate * dt
                    if (beepPhase >= 1f) beepPhase -= 1f
                    // piep in de eerste helft van de periode, met zachte flanken
                    val p = beepPhase / 0.5f
                    gate = when {
                        p >= 1f -> 0f
                        p < beepEdge -> p / beepEdge
                        p > 1f - beepEdge -> (1f - p) / beepEdge
                        else -> 1f
                    }
                } else beepPhase = 0f
                tone *= gate
            }

            var mix = tone * curAmp * 0.6f
            if (fun_ || whale.audible) {
                mix += whale.next(fun_ && c.active, level) * whaleGain
            }
            // zachte begrenzer i.p.v. hard afknippen (geen kraak bij pieken)
            val m = (mix * master).coerceIn(-3f, 3f)
            val v = m * (27f + m * m) / (27f + 9f * m * m)
            out[i] = (v * 32000f).toInt().toShort()
        }
    }
}
