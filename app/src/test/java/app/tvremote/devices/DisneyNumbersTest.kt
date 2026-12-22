package app.tvremote.devices

import app.tvremote.core.search.HuluEpisode
import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Futurama's "Beef": S11 E1 here (TMDB), S14 E1 in Disney+. It says so, and plays that very episode. */
class DisneyNumbersTest {
    private fun opt(id: String, url: String = "", viaHulu: Boolean = false, throughHulu: Boolean = false) =
        WatchOption(id, id, Services.byApiId(id), url, "subscription", null, true, viaHulu, throughHulu = throughHulu)
    private fun ep(vararg o: WatchOption, pending: Boolean = false) =
        EpisodeItem(11, 1, "Beef", LocalDate.of(2026, 8, 3), o.toList(), pendingLink = pending)
    private val beef = HuluEpisode(14, 1, "Beef", "f7af321b-5762-4028-9c53-adb387c8eb70")

    @Test fun opensTheEpisodeAndSaysItsNumberThere() {
        listOf(opt("disney"), opt("disney", viaHulu = true), opt("disney", "https://www.disneyplus.com/play/another-one", throughHulu = true)).forEach { stand ->
            val e = ep(stand, pending = true).withHulu(beef)
            assertEquals("https://www.disneyplus.com/play/f7af321b-5762-4028-9c53-adb387c8eb70", e.options.single().url)
            assertFalse(e.pendingLink)
            assertFalse(e.options.single().viaHulu)
            assertEquals("S14 E1 in Disney+", e.appNote)
            // Our own number, and so the watched mark, stays.
            assertEquals("S11E1", e.key)
        }
    }

    @Test fun sameNumberSaysNothing() =
        assertNull(ep(opt("disney", throughHulu = true)).withHulu(beef.copy(season = 11)).appNote)

    @Test fun otherAppsAreUntouched() {
        val netflix = ep(opt("netflix", "https://www.netflix.com/watch/1"))
        assertEquals(netflix, netflix.withHulu(beef))
        // Nothing on Hulu's page matched it: the catalog's link stays.
        val own = ep(opt("disney", "https://www.disneyplus.com/play/x"))
        assertEquals(own, own.withHulu(null))
        // Another app plays first: the Disney+ number would only confuse.
        val both = ep(opt("netflix", "https://www.netflix.com/watch/1"), opt("disney", throughHulu = true)).withHulu(beef)
        assertNull(both.appNote)
        assertEquals("https://www.netflix.com/watch/1", both.options.first().url)
    }
}
