package app.tvremote.devices

import app.tvremote.core.atv.AtvButton
import app.tvremote.data.TvEntry
import kotlinx.coroutines.flow.StateFlow

/**
 * A TV with its own smarts (Roku TV, Google TV): it is both the room's TV and, without an
 * Apple TV, its player. The hub drives every kind through this, so a feature added here works
 * on all of them.
 */
interface SmartTv {
    /** "Roku TV", "Google TV": how the device is named in chips and messages. */
    val kindName: String
    /** The TV's own home screen, named in the input bar. */
    val homeLabel: String
    val isOn: StateFlow<Boolean?>
    val status: StateFlow<LinkStatus>
    val entry: TvEntry?

    suspend fun press(button: AtvButton)
    suspend fun longPress(button: AtvButton)
    /** A key from the full TV remote page (Samsung key names). */
    suspend fun tvKey(samsungKey: String)
    suspend fun volumeStep(up: Boolean)
    suspend fun mute()
    /** [ROKU_HOME] for the TV's home screen, or "InputHDMI1".."InputHDMI4". */
    suspend fun goTo(input: String)
    suspend fun powerOn()
    suspend fun powerOff()
    suspend fun refreshPower(): Boolean?
    suspend fun waitUntilOn(timeoutMs: Long = 20_000): Boolean
    suspend fun typeText(text: String)
    suspend fun playPause()
    suspend fun skip(forward: Boolean)
    /** Re-reads the TV's state (power, reachability). */
    suspend fun refreshState()

    /** The app (or input) in front, by name ("Netflix"), when the device can tell; null on its home screen or when unknown. */
    val frontApp: StateFlow<String?>
    /** Awake but idle, with its screensaver on (Fire TV only). */
    val screensaver: StateFlow<Boolean> get() = NEVER
    /** What has to be fixed before it works again ("Needs approval", "Needs pairing"), or null. */
    val needsYou: String? get() = null

    companion object {
        /** The inputs every smart TV kind offers, named the same way. */
        val INPUTS = listOf("InputHDMI1", "InputHDMI2", "InputHDMI3", "InputHDMI4")
        private val NEVER: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    }
}
