package app.tvremote.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Guardrails against interrupting what's on by accident. An action that would take over the
 * screen (another input, another app, Play on something else, turning things off) runs at once
 * when nothing is playing, and asks first when something is playing or paused. The question is
 * the house, drawn by [HouseDrawerLayer].
 */
object Guard {
    enum class Kind {
        /** Plays something: any room can have it. */
        PLAY,
        /** Turns this room off. */
        OFF,
        /** Something else on this room's TV: another input, another app. */
        OTHER,
    }

    /**
     * What's being asked about. [now] is what it would interrupt in the active room; null when
     * that room's TV is just off. [action] names it: "Play Dune", "Switch to HDMI 2".
     */
    class Pending(
        val now: DeviceHub.NowPlaying?, val action: String, val kind: Kind = Kind.OTHER,
        /** The posters of what's to play: one, or a mix's shows. */
        val posters: List<String?> = emptyList(),
        val run: () -> Unit,
    )

    val pending = mutableStateOf<Pending?>(null)

    /**
     * Play: asks first when something is playing (as [check] does), or when the room's TV is
     * known to be off, so a TV doesn't turn on in the wrong room. An unknown state (a Roku stick
     * can't tell) plays at once.
     */
    fun play(hub: DeviceHub, action: String, posters: List<String?>, run: () -> Unit) {
        hub.scope.launch(Dispatchers.Main) {
            // Greyed out: nothing of yours answers here. Check once more in case that just changed.
            if (hub.playReady.value == false) {
                runCatching { hub.findHouseHere() }
                if (hub.playReady.value == false) {
                    Haptics.tick()
                    hub.say("Can't reach any of your devices. Join the Wi-Fi of a house with your TVs.")
                    return@launch
                }
            }
            val now = runCatching { hub.playingNow() }.getOrNull()
            if (now != null || hub.activeOn.value == false) ask(Pending(now, action, Kind.PLAY, posters, run)) else run()
        }
    }

    fun play(hub: DeviceHub, action: String, poster: String?, run: () -> Unit) = play(hub, action, listOf(poster), run)

    /** Runs [run] now, or asks first if something is playing. [action] names it: "Switch to HDMI 2". */
    fun check(hub: DeviceHub, action: String, kind: Kind = Kind.OTHER, run: () -> Unit) {
        hub.scope.launch(Dispatchers.Main) {
            val now = runCatching { hub.playingNow() }.getOrNull()
            if (now == null) run() else ask(Pending(now, action, kind, run = run))
        }
    }

    private fun ask(p: Pending) { Haptics.tick(); pending.value = p }
}

/**
 * Greys out a Play button while none of your devices can be reached (see [DeviceHub.playReady]).
 * Tapping it still explains why.
 */
@Composable
fun Modifier.playDim(): Modifier {
    val ready by app.tvremote.TvRemoteApp.instance.hub.playReady.collectAsState()
    return if (ready != false) this else this.then(Modifier.alpha(0.35f))
}
