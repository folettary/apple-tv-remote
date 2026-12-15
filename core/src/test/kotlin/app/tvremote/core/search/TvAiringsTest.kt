package app.tvremote.core.search

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvAiringsTest {
    private val sat = LocalDate.parse("2026-12-13")
    private val sun = LocalDate.parse("2026-12-14")

    @Test fun namesMatchAcrossSpellings() {
        val mine = TvAirings.baseChannels
        assertEquals("NBC", TvAirings.channelFor(listOf("NBC"), mine))
        assertEquals("USA", TvAirings.channelFor(listOf("USA"), mine))
        assertEquals("CW", TvAirings.channelFor(listOf("CW"), mine))
        assertEquals("E!", TvAirings.channelFor(listOf("E!"), mine))
        assertEquals("MS NOW", TvAirings.channelFor(listOf("MS NOW"), mine))
    }

    @Test fun streamersNeverMatchChannels() {
        val mine = TvAirings.baseChannels
        assertNull(TvAirings.channelFor(listOf("Paramount+"), mine))
        assertNull(TvAirings.channelFor(listOf("Disney+"), mine))
        assertNull(TvAirings.channelFor(listOf("Netflix"), mine))
        assertNull(TvAirings.channelFor(listOf("Paramount+ with Showtime"), mine))
        assertNull(TvAirings.channelFor(listOf("NBC"), emptyList()))
    }

    @Test fun nextDayOnlyWithThePartnerApp() {
        assertTrue(TvAirings.streamsNextDay(listOf("NBC"), listOf("peacock")))
        assertTrue(TvAirings.streamsNextDay(listOf("ABC"), listOf("hulu")))
        assertTrue(TvAirings.streamsNextDay(listOf("FX"), listOf("disney")))
        assertTrue(TvAirings.streamsNextDay(listOf("CBS"), listOf("paramount")))
        assertFalse(TvAirings.streamsNextDay(listOf("NBC"), listOf("netflix")))
        assertFalse(TvAirings.streamsNextDay(listOf("Peacock"), listOf("peacock")))
    }

    @Test fun recordedShowIsOutOnBroadcastDay() {
        // SNL: NBC Saturday, Peacock Sunday, recorded on YouTube TV.
        val w = TvAirings.ways(sat, sun, streams = true, channel = "NBC", recorded = true)
        assertEquals(sat, w.outDate)
        assertTrue(w.onYouTubeTv)
        assertTrue(w.playOnYouTubeTv)
    }

    @Test fun notRecordedShowsTheLineButWaitsForStreaming() {
        val w = TvAirings.ways(sat, sun, streams = true, channel = "NBC", recorded = false)
        assertEquals(sun, w.outDate)
        assertTrue(w.onYouTubeTv)
        assertFalse(w.playOnYouTubeTv)
    }

    @Test fun streamingAsSoonMeansNoYouTubeTvLine() {
        val w = TvAirings.ways(sat, sat, streams = true, channel = "NBC", recorded = true)
        assertEquals(sat, w.outDate)
        assertFalse(w.onYouTubeTv)
        // Streams first (Dexter: Paramount+ Friday, Showtime Sunday): streaming wins.
        val fri = LocalDate.parse("2026-12-11")
        assertEquals(fri, TvAirings.ways(sat, fri, streams = true, channel = "NBC", recorded = true).outDate)
    }

    @Test fun onlyOnTvWhenNotOnYourApps() {
        val w = TvAirings.ways(sat, null, streams = false, channel = "NBC", recorded = true)
        assertEquals(sat, w.outDate)
        assertTrue(w.playOnYouTubeTv)
    }

    @Test fun onlyOnTvAndNotRecordedHasNoComingDate() {
        // Nothing to watch it on: no "out" date until it's on one of your apps or you record it.
        val fri = LocalDate.parse("2026-12-11")
        val w = TvAirings.ways(sat, sat, streams = false, channel = "NBC", recorded = false, today = fri)
        assertEquals(null, w.outDate)
        assertTrue(w.onYouTubeTv)
        assertFalse(w.playOnYouTubeTv)
        // Already aired: the date stays, as a record of when it aired.
        assertEquals(sat, TvAirings.ways(sat, sat, streams = false, channel = "NBC", recorded = false, today = sun).outDate)
    }

    @Test fun notOnYourChannelsChangesNothing() {
        val w = TvAirings.ways(sat, sun, streams = true, channel = null, recorded = true)
        assertEquals(sun, w.outDate)
        assertFalse(w.onYouTubeTv)
    }

    @Test fun networkShowsPlayOnTheirNextDayPartner() {
        assertEquals("peacock", TvAirings.partnerApp(listOf("NBC"), listOf("prime", "peacock")))
        assertEquals("disney", TvAirings.partnerApp(listOf("ABC"), listOf("disney")))
        assertEquals("hulu", TvAirings.partnerApp(listOf("ABC"), listOf("hulu")))
        assertEquals(null, TvAirings.partnerApp(listOf("NBC"), listOf("prime")))
        assertEquals(null, TvAirings.partnerApp(listOf("HBO"), listOf("hbo")))
    }

    @Test fun ryansLineupMatchesTmdbSpellings() {
        val mine = TvAirings.baseChannels
        assertEquals("Nat Geo WILD", TvAirings.channelFor(listOf("Nat Geo WILD"), mine))
        assertEquals("BTN", TvAirings.channelFor(listOf("BTN"), mine))
        assertEquals("Turner Classic Movies", TvAirings.channelFor(listOf("Turner Classic Movies"), mine))
        assertEquals("Fox Sports 1", TvAirings.channelFor(listOf("Fox Sports 1"), mine))
        assertEquals("The CW", TvAirings.channelFor(listOf("The CW"), mine))
        // In his guide though hidden from it.
        assertEquals("Hallmark Channel", TvAirings.channelFor(listOf("Hallmark Channel"), mine))
        assertEquals("Hallmark Movies & Mysteries", TvAirings.channelFor(listOf("Hallmark Movies & Mysteries"), mine))
        assertEquals("GSN", TvAirings.channelFor(listOf("GSN"), mine))
        // Not in his guide at all.
        assertNull(TvAirings.channelFor(listOf("Lifetime"), mine))
        assertNull(TvAirings.channelFor(listOf("A&E"), mine))
    }
}
