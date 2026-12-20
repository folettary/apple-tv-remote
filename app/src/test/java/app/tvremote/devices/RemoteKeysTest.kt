package app.tvremote.devices

import app.tvremote.core.atv.AtvButton
import app.tvremote.core.firetv.FtvKey
import app.tvremote.core.googletv.GtvKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Every button on the remote pages does something on every device kind that shows it. A key
 * dropped from one device's table makes that button silently do nothing on that device only,
 * which no screen test notices.
 */
class RemoteKeysTest {
    /** The TV remote page's keys (TvRemoteScreen: d-pad, Back, Home, Settings, playback) on every smart TV. */
    private val everyTv = listOf(
        "KEY_UP", "KEY_DOWN", "KEY_LEFT", "KEY_RIGHT", "KEY_ENTER",
        "KEY_RETURN", "KEY_EXIT", "KEY_HOME", "KEY_MENU",
        "KEY_PLAY", "KEY_PAUSE", "KEY_REWIND", "KEY_FF",
    )

    @Test fun tvRemotePageOnRoku() {
        (everyTv + listOf("KEY_CHUP", "KEY_CHDOWN", "KEY_REPLAY", "KEY_VOLUP", "KEY_VOLDOWN", "KEY_MUTE", "KEY_POWER"))
            .forEach { assertNotNull("Roku: $it", RokuLink.keyForSamsung(it)) }
        assertEquals("InputHDMI2", RokuLink.keyForSamsung("KEY_HDMI2"))
    }

    @Test fun tvRemotePageOnGoogleTv() {
        (everyTv + listOf("KEY_CHUP", "KEY_CHDOWN", "KEY_SOURCE", "KEY_VOLUP", "KEY_VOLDOWN", "KEY_MUTE", "KEY_POWER"))
            .forEach { assertNotNull("Google TV: $it", GoogleTvLink.keyForSamsung(it)) }
        assertEquals(GtvKey.TV_INPUT_HDMI_1 + 1, GoogleTvLink.keyForSamsung("KEY_HDMI2"))
    }

    @Test fun tvRemotePageOnFireTv() {
        // No channel rocker or input menu on a Fire TV; volume, mute and power go through CEC instead.
        everyTv.forEach { assertNotNull("Fire TV: $it", FireTvLink.keyForSamsung(it)) }
    }

    @Test fun remoteTabButtonsMeanTheSameEverywhere() {
        // The Siri remote's Menu is Back, its Select is OK, on every device.
        assertEquals("Back", RokuLink.keyFor(AtvButton.MENU))
        assertEquals(GtvKey.BACK, GoogleTvLink.keyFor(AtvButton.MENU))
        assertEquals(FtvKey.BACK, FireTvLink.keyFor(AtvButton.MENU))
        assertEquals("Select", RokuLink.keyFor(AtvButton.SELECT))
        assertEquals(GtvKey.DPAD_CENTER, GoogleTvLink.keyFor(AtvButton.SELECT))
        assertEquals(FtvKey.DPAD_CENTER, FireTvLink.keyFor(AtvButton.SELECT))
        assertEquals("Home", RokuLink.keyFor(AtvButton.HOME))
        assertEquals(GtvKey.HOME, GoogleTvLink.keyFor(AtvButton.HOME))
        assertEquals(FtvKey.HOME, FireTvLink.keyFor(AtvButton.HOME))
        assertEquals("Play", RokuLink.keyFor(AtvButton.PLAY_PAUSE))
        assertEquals(GtvKey.MEDIA_PLAY_PAUSE, GoogleTvLink.keyFor(AtvButton.PLAY_PAUSE))
        assertEquals(FtvKey.MEDIA_PLAY_PAUSE, FireTvLink.keyFor(AtvButton.PLAY_PAUSE))
    }

    @Test fun sleepAndWakeAreNotSwapped() {
        assertEquals("PowerOff", RokuLink.keyFor(AtvButton.SLEEP))
        assertEquals("PowerOn", RokuLink.keyFor(AtvButton.WAKE))
        assertEquals(GtvKey.SLEEP, GoogleTvLink.keyFor(AtvButton.SLEEP))
        assertEquals(GtvKey.WAKEUP, GoogleTvLink.keyFor(AtvButton.WAKE))
        assertEquals(FtvKey.SLEEP, FireTvLink.keyFor(AtvButton.SLEEP))
        assertEquals(FtvKey.WAKEUP, FireTvLink.keyFor(AtvButton.WAKE))
    }
}
