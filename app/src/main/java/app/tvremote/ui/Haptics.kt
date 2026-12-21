package app.tvremote.ui

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import app.tvremote.TvRemoteApp

/**
 * Vibration for the remote, through the vibrator itself. View haptics follow the phone's
 * "touch feedback" setting (often off on Samsung), so they can do nothing at all.
 *
 * Each kind of moment has its own feel, so you can tell what happened without looking: volume
 * clicks like a detent (firmer every 5 steps, a soft wall at 0 and at the top), Play that worked
 * gives a rising double pulse, the TV turning on a slow swell and off a falling thud, and anything
 * that failed two short taps. Phones with rich haptics (Android 11+ with composition primitives)
 * get the crafted versions; others get the closest simple effect.
 */
object Haptics {
    private val vibrator: Vibrator? by lazy { TvRemoteApp.instance.getSystemService(Vibrator::class.java) }
    private val on get() = TvRemoteApp.instance.prefs.haptics

    private fun play(predefined: Int, fallbackMs: Long, amplitude: Int) {
        if (!on) return
        val v = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(predefined))
            else v.vibrate(VibrationEffect.createOneShot(fallbackMs, amplitude))
        }
    }

    /** One primitive step of a composition: which primitive, how strong (0..1), and the gap before it (ms). */
    private class Step(val primitive: Int, val scale: Float, val delayMs: Int = 0)

    /**
     * Plays [steps] as one composition when the phone supports every primitive in it; otherwise
     * runs [fallback]. Returns nothing either way: haptics never get in the way of the action.
     */
    private fun compose(steps: List<Step>, fallback: () -> Unit) {
        if (!on) return
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            val ids = steps.map { it.primitive }.distinct().toIntArray()
            val supported = runCatching { v.areAllPrimitivesSupported(*ids) }.getOrDefault(false)
            if (supported) {
                val c = VibrationEffect.startComposition()
                steps.forEach { c.addPrimitive(it.primitive, it.scale.coerceIn(0f, 1f), it.delayMs) }
                if (runCatching { v.vibrate(c.compose()) }.isSuccess) return
            }
        }
        fallback()
    }

    /** A waveform with amplitudes when the motor can vary its strength, else one plain buzz of [plainMs]. */
    private fun wave(timings: LongArray, amplitudes: IntArray, plainMs: Long) {
        if (!on) return
        val v = vibrator ?: return
        runCatching {
            if (v.hasAmplitudeControl()) v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            else v.vibrate(VibrationEffect.createOneShot(plainMs, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    // Composition primitives. Inlined constants; each is only played on phones that report support.
    private const val CLICK = VibrationEffect.Composition.PRIMITIVE_CLICK
    private const val THUD = VibrationEffect.Composition.PRIMITIVE_THUD
    private const val SLOW_RISE = VibrationEffect.Composition.PRIMITIVE_SLOW_RISE
    private const val QUICK_FALL = VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
    private const val TICK = VibrationEffect.Composition.PRIMITIVE_TICK
    private const val LOW_TICK = VibrationEffect.Composition.PRIMITIVE_LOW_TICK

    /** Light tick: each step while swiping on the touchpad, volume repeats. */
    fun tick() = play(if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_TICK else 0, 8, 60)

    /** Crisp click: button presses and taps on the touchpad. */
    fun click() = play(if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_CLICK else 0, 14, 140)

    /** Heavier thud: long presses. */
    fun heavy() = play(if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_HEAVY_CLICK else 0, 24, 220)

    /**
     * One volume step, felt like a detent on a dial. [level] is the level it lands on when the app
     * knows it (Sonos): every 5th step clicks firmer, and 0 or the top bumps into a soft wall.
     * Unknown level: the plain light detent.
     */
    fun volumeStep(level: Int?, max: Int = 100) {
        when {
            level != null && (level <= 0 || level >= max) -> wall()
            level != null && level % 5 == 0 -> compose(listOf(Step(CLICK, 0.75f))) { click() }
            else -> compose(listOf(Step(LOW_TICK, 0.9f))) { tick() }
        }
    }

    /** The end of the range: a firm bump that dies away. */
    fun wall() = compose(listOf(Step(THUD, 0.8f), Step(TICK, 0.3f, 40))) {
        wave(longArrayOf(0, 18, 20, 12), intArrayOf(0, 255, 0, 90), 30)
    }

    /** Play worked (the show is on the TV): a soft pulse, then a firmer one. */
    fun success() = compose(listOf(Step(CLICK, 0.45f), Step(CLICK, 1f, 70))) {
        wave(longArrayOf(0, 12, 70, 18), intArrayOf(0, 110, 0, 255), 30)
    }

    /** The TV is turning on: a slow swell that lands on a click. */
    fun powerOn() = compose(listOf(Step(SLOW_RISE, 0.7f), Step(CLICK, 0.8f, 20))) {
        wave(longArrayOf(0, 40, 40, 40, 40, 16), intArrayOf(0, 40, 90, 150, 0, 255), 60)
    }

    /**
     * One step while you hold the off pad to turn on, [p] how full it is (0..1): starts barely
     * there and grows firmer as it fills (the pad calls it closer together, too).
     */
    fun holdStep(p: Float) {
        val k = p.coerceIn(0f, 1f)
        compose(listOf(Step(LOW_TICK, 0.12f + 0.6f * k))) {
            if (!on) return@compose
            val v = vibrator ?: return@compose
            runCatching {
                if (v.hasAmplitudeControl()) v.vibrate(VibrationEffect.createOneShot(6, (25 + 150 * k).toInt().coerceIn(1, 255)))
                else if (k > 0.5f) tick()
            }
        }
    }

    /** The hold is full and the room turns on: one solid, satisfying thunk with a soft tail. */
    fun holdLanded() = compose(listOf(Step(THUD, 1f), Step(CLICK, 0.9f, 25), Step(TICK, 0.35f, 60))) {
        wave(longArrayOf(0, 30, 25, 14, 50, 8), intArrayOf(0, 255, 0, 200, 0, 70), 40)
    }

    /** The TV is turning off: a falling thud. */
    fun powerOff() = compose(listOf(Step(THUD, 1f), Step(QUICK_FALL, 0.5f, 10))) {
        wave(longArrayOf(0, 24, 30, 30), intArrayOf(0, 255, 120, 40), 40)
    }

    /** Something didn't work: two short, even taps you can tell apart from a success. */
    fun fail() = compose(listOf(Step(CLICK, 0.8f), Step(CLICK, 0.8f, 90))) {
        wave(longArrayOf(0, 16, 90, 16), intArrayOf(0, 200, 0, 200), 50)
    }
}
