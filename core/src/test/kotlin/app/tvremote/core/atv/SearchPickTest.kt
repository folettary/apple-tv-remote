package app.tvremote.core.atv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SearchPickTest {
    @Test fun movieTitleMatches() {
        assertEquals(true, SearchPick.matches("Glass Onion: A Knives Out Mystery", "Glass Onion: A Knives Out Mystery", null, null))
        assertEquals(true, SearchPick.matches("The Irishman", "Irishman", null, null))
    }

    @Test fun showMatchesOnSeriesOrTitle() {
        // Series name with the episode as the title.
        assertEquals(true, SearchPick.matches("Stranger Things", "Chapter One: The Vanishing of Will Byers", "Stranger Things", null))
        // Show in the title, episode in the subtitle.
        assertEquals(true, SearchPick.matches("Wednesday", "Wednesday", null, "Wednesday's Child Is Full of Woe"))
        // Netflix often adds the season: "Stranger Things: Season 4".
        assertEquals(true, SearchPick.matches("Stranger Things", "Stranger Things: Season 4", null, null))
    }

    @Test fun punctuationAndTagsDontMatter() {
        assertEquals(true, SearchPick.matches("Love, Death & Robots", "Love Death and Robots", null, null))
        assertEquals(true, SearchPick.matches("The Office (U.S.)", "The Office", null, null))
        assertEquals(true, SearchPick.matches("Frankenstein (2025)", "Frankenstein", null, null))
    }

    @Test fun otherTitleDoesNotMatch() {
        // A spin-off listed first is the risk this check is for.
        assertEquals(false, SearchPick.matches("Squid Game", "Squid Game: The Challenge", null, null))
        assertEquals(false, SearchPick.matches("Dark", "Ozark", null, null))
        assertEquals(false, SearchPick.matches("Narcos", "Bridgerton", "Bridgerton", "Diamond of the First Water"))
    }

    @Test fun nothingNamedIsUnknown() {
        assertNull(SearchPick.matches("Dark", null, null, null))
        assertNull(SearchPick.matches("Dark", "", "  ", null))
    }
}
