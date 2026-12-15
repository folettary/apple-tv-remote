package app.tvremote.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusIconTest {
    @Test fun oneRoomHasNoBadge() = assertNull(StatusIcon.badge("Living Room", listOf("Living Room")))

    @Test fun firstLetter() = assertEquals("L", StatusIcon.badge("Living Room", listOf("Living Room", "Den")))

    @Test fun sameFirstLetterGetsTwo() {
        val rooms = listOf("Bedroom", "Basement", "Den")
        assertEquals("Be", StatusIcon.badge("Bedroom", rooms))
        assertEquals("Ba", StatusIcon.badge("Basement", rooms))
        assertEquals("D", StatusIcon.badge("Den", rooms))
    }

    @Test fun onlyTvStatesShowTheRoom() = assertEquals(
        setOf(StatusIcon.State.TV_ON, StatusIcon.State.PLAYING, StatusIcon.State.PAUSED),
        StatusIcon.State.values().filter { it.tv }.toSet(),
    )
}
