package app.tvremote.devices

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How loud a room is, as its Sonos or TV says it: [level] of [max]. Only ever what the device reported. */
data class RoomVolume(val level: Int, val muted: Boolean = false, val max: Int = 100) {
    val share: Float get() = (level / max.toFloat()).coerceIn(0f, 1f)
}

/**
 * The last volume or mute press made from the app, for the edge light (EdgeLight.kt). [steps] says
 * which way; [n] adds up presses made close together, which is all there is to show in a room whose
 * TV doesn't say its level. [missed]: it never reached the TV.
 */
data class VolumeMove(
    val id: Long = 0, val at: Long = 0, val room: String = "", val steps: Int = 0, val n: Int = 0,
    val mute: Boolean = false, val missed: Boolean = false,
) {
    /** The press after this one: it adds to the count while the light is still up. */
    fun then(steps: Int, room: String, now: Long): VolumeMove {
        val together = id > 0 && room == this.room && now - at < STAYS_MS
        val sum = (if (together && !mute) n else 0) + steps
        return VolumeMove(id + 1, now, room, steps, if (sum == 0) steps else sum, missed = together && missed)
    }

    companion object {
        /** How long the light stays after the last press. */
        const val STAYS_MS = 1_600L
    }
}

/** Keeps asking a device that doesn't announce its volume while you're changing it, and once more after. */
internal class VolumeLook(private val scope: CoroutineScope, private val ask: suspend () -> Unit) {
    @Volatile private var until = 0L
    private var job: Job? = null

    @Synchronized fun soon() {
        until = System.currentTimeMillis() + 900
        if (job?.isActive == true) return
        job = scope.launch { do { delay(250); runCatching { ask() } } while (System.currentTimeMillis() < until) }
    }
}
