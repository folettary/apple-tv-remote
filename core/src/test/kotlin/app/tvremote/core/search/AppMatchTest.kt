package app.tvremote.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMatchTest {
    @Test fun appleTvNames() {
        assertEquals("disney", AppMatch.serviceId("Disney+"))
        assertEquals("hbo", AppMatch.serviceId("HBO Max"))
        assertEquals("prime", AppMatch.serviceId("Prime Video"))
        assertEquals("paramount", AppMatch.serviceId("Paramount+"))
        assertEquals("apple", AppMatch.serviceId("Apple TV"))
    }

    @Test fun rokuNames() {
        assertEquals("disney", AppMatch.serviceId("Disney Plus"))
        assertEquals("hbo", AppMatch.serviceId("Max"))
        assertEquals("netflix", AppMatch.serviceId("Netflix"))
        assertEquals("youtubetv", AppMatch.serviceId("YouTube TV"))
        assertEquals("youtube", AppMatch.serviceId("YouTube"))
        assertEquals("prime", AppMatch.serviceId("Amazon Prime Video"))
    }

    @Test fun packages() {
        assertEquals("netflix", AppMatch.serviceId("com.netflix.ninja"))
        assertEquals("disney", AppMatch.serviceId("com.disney.disneyplus"))
        assertEquals("prime", AppMatch.serviceId("com.amazon.firebat"))
        assertEquals("peacock", AppMatch.serviceId("com.peacocktv.peacockandroid"))
        assertEquals("youtubetv", AppMatch.serviceId("com.google.android.youtube.tvunplugged"))
        assertEquals("hbo", AppMatch.serviceId("com.wbd.stream"))
    }

    @Test fun huluIsDisney() = assertEquals("disney", AppMatch.serviceId("Hulu"))

    @Test fun unknown() {
        assertNull(AppMatch.serviceId(null))
        assertNull(AppMatch.serviceId("Settings"))
        assertNull(AppMatch.serviceId("Pluto TV"))
    }
}
