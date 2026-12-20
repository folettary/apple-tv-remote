package app.tvremote.devices

import kotlinx.coroutines.flow.StateFlow

/**
 * A room's TV itself (a Vizio or an LG), paired beside a Roku or Fire TV stick: it takes the
 * room's power and volume and says whether the TV is on, which a stick can only pass on over
 * HDMI-CEC (and a Roku stick can't do for volume at all). The stick keeps the remote, apps and
 * Play. See DeviceHub.tvPanel for when one is used.
 */
interface TvPanel {
    /** "Vizio", "LG": the chip's label and how messages name it. */
    val brand: String
    /** Whether the TV is on; null until it has answered. */
    val isOn: StateFlow<Boolean?>
    val status: StateFlow<LinkStatus>
    /** What to change on the TV so the app can turn it on from fully off. */
    val wakeHelp: String

    /** The room changed: forget what the last room's TV said. */
    fun reset()
    suspend fun powerOn()
    suspend fun powerOff()
    suspend fun volumeStep(up: Boolean)
    suspend fun mute()
    /** Asks the TV whether it's on. Null when it can't be reached (then it reads as off). */
    suspend fun refreshPower(): Boolean?
}
