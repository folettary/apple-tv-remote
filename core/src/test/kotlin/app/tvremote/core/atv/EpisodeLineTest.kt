package app.tvremote.core.atv

import kotlin.test.Test
import kotlin.test.assertEquals

class EpisodeLineTest {
    @Test fun readsDisneyEpisodeLine() {
        val m = EPISODE_LINE.find("S6:E2 The Girl with the Curls")!!
        assertEquals(listOf("6", "2", "The Girl with the Curls"), m.groupValues.drop(1))
    }
    @Test fun readsBareEpisode() {
        val m = EPISODE_LINE.find("S10 E12")!!
        assertEquals(listOf("10", "12", ""), m.groupValues.drop(1))
    }
}
