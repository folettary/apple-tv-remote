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
    /** The TV's volume when it says; null until then, or when it isn't the TV's to change (a soundbar has the sound). */
    val volume: StateFlow<RoomVolume?>
    /** What to change on the TV so the app can turn it on from fully off. */
    val wakeHelp: String

    /** The room changed: forget what the last room's TV said. */
    fun reset()
    suspend fun powerOn()
    suspend fun powerOff()
    suspend fun volumeStep(up: Boolean)
    suspend fun mute()
    /** Goes straight to [level]. False when this TV can only be stepped there. */
    suspend fun setVolume(level: Int): Boolean = false
    /** Asks a TV that doesn't announce its volume what it is now. */
    suspend fun refreshVolume() {}
    /** Asks the TV whether it's on. Null when it can't be reached (then it reads as off). */
    suspend fun refreshPower(): Boolean?
    /** Asks the TV, and looks for it on the whole Wi-Fi when it isn't at its last address. True when it answers. */
    suspend fun look(): Boolean
}
