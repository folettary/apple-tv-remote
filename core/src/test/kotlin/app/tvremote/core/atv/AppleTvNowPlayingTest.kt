package app.tvremote.core.atv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the Apple TV's Now Playing card shows, fed the Media Remote messages the Apple TV sends
 * (no network). Each case is a bug that shipped once: Netflix's preview player wiping the show
 * (PR 22), HBO Max's blank title mid-movie, YouTube TV hidden behind a paused Paramount+ show
 * (PR 45), Disney+'s one-line "S6:E2 ..." episode.
 */
class AppleTvNowPlayingTest {
    private fun mrp() = AirPlayMrp("127.0.0.1", 1, ClientIdentity(name = "Test Phone"), CoroutineScope(SupervisorJob() + Dispatchers.IO))

    private fun path(bundle: String, app: String? = null, player: String? = null) = PbWriter()
        .msg(2, PbWriter().str(2, bundle).also { w -> app?.let { w.str(7, it) } })
        .also { w -> player?.let { w.msg(3, PbWriter().str(1, it)) } }

    /** Content item metadata: title (1), subtitle (2), episode line (7), season (10), episode (11), length (14), position (35), series (63). */
    private fun meta(
        title: String? = null, subtitle: String? = null, line: String? = null, season: Int? = null, episode: Int? = null,
        lengthS: Double? = null, positionS: Double? = null, series: String? = null,
    ) = PbWriter().also { w ->
        title?.let { w.str(1, it) }; subtitle?.let { w.str(2, it) }; line?.let { w.str(7, it) }
        season?.let { w.int(10, it.toLong()) }; episode?.let { w.int(11, it.toLong()) }
        lengthS?.let { w.double(14, it) }; positionS?.let { w.double(35, it) }; series?.let { w.str(63, it) }
    }

    /** SET_STATE (type 4) for one player: [state] 1 = playing, 2 = paused. */
    private fun AirPlayMrp.state(path: PbWriter, state: Int?, itemId: String? = null, meta: PbWriter? = null) {
        val s = PbWriter().msg(9, path)
        state?.let { s.int(6, it.toLong()) }
        if (itemId != null || meta != null) {
            val item = PbWriter().also { i -> itemId?.let { i.str(1, it) }; meta?.let { i.msg(2, it) } }
            s.msg(3, PbWriter().msg(2, item))
        }
        handle(PbMessage.read(PbWriter().int(1, 4).msg(9, s).toBytes()))
    }

    /** SET_NOW_PLAYING_PLAYER (type 47): the app says which of its players is current. */
    private fun AirPlayMrp.currentPlayer(path: PbWriter) =
        handle(PbMessage.read(PbWriter().int(1, 47).msg(51, PbWriter().msg(1, path)).toBytes()))

    /** SET_NOW_PLAYING_CLIENT (type 46): the app the Apple TV calls current. */
    private fun AirPlayMrp.currentApp(bundle: String, name: String) =
        handle(PbMessage.read(PbWriter().int(1, 46).msg(50, PbWriter().msg(1, PbWriter().str(2, bundle).str(7, name))).toBytes()))

    @Test fun showWithSeasonAndEpisode() {
        val m = mrp()
        m.state(path("com.netflix.Netflix", "Netflix"), 1, "ep1", meta("Chapter One: The Vanishing", "Stranger Things", season = 1, episode = 1, lengthS = 2900.0, positionS = 120.0, series = "Stranger Things"))
        val np = m.nowPlaying.value!!
        assertEquals("Netflix", np.app)
        assertEquals("Chapter One: The Vanishing", np.title)
        assertEquals("Stranger Things", np.series)
        assertEquals(1, np.season); assertEquals(1, np.episode)
        assertTrue(np.playing)
        assertEquals(2900.0, np.durationS)
    }

    @Test fun movieHasNoSeasonOrEpisode() {
        val m = mrp()
        m.state(path("com.wbd.stream"), 2, "dune", meta("Dune: Part Two", lengthS = 9960.0, positionS = 3600.0))
        val np = m.nowPlaying.value!!
        assertEquals("HBO Max", np.app) // named from the bundle when the app sends no name
        assertEquals("Dune: Part Two", np.title)
        assertNull(np.season); assertNull(np.episode)
        assertFalse(np.playing)
        // Paused: the position stays where it was.
        assertEquals(np.positionMs(np.elapsedAtMs), np.positionMs(np.elapsedAtMs + 60_000))
    }

    /** Ryan, Dec 21: HBO Max sends a blank title and the movie's name in field 7. */
    @Test fun hboMaxNamesTheMovieInFieldSeven() {
        val m = mrp()
        m.state(path("com.wbd.stream"), 1, "fockers", meta("", line = "Meet the Fockers", lengthS = 6923.0, positionS = 20.0))
        val np = m.nowPlaying.value!!
        assertEquals("HBO Max", np.app)
        assertEquals("Meet the Fockers", np.title)
        assertNull(np.season); assertNull(np.subtitle)
    }

    @Test fun previewPlayerDoesNotWipeTheShow() {
        // PR 22: Netflix runs a second (trailer) player; its untitled item wiped the show's title and seek bar.
        val m = mrp()
        m.currentPlayer(path("com.netflix.Netflix", player = "main"))
        m.state(path("com.netflix.Netflix", "Netflix", "main"), 1, "ep", meta("The Hellfire Club", season = 4, episode = 1, lengthS = 4600.0, positionS = 10.0))
        m.currentPlayer(path("com.netflix.Netflix", player = "preview"))
        m.state(path("com.netflix.Netflix", "Netflix", "preview"), 1, "trailer", meta(lengthS = 90.0))
        val np = m.nowPlaying.value!!
        assertEquals("The Hellfire Club", np.title)
        assertEquals(4, np.season)
        assertEquals(4600.0, np.durationS)
    }

    @Test fun blankTitleMidMovieKeepsTheName() {
        // HBO Max sends an empty title partway through; the card then said "TV Remote is running".
        val m = mrp()
        m.state(path("com.wbd.stream", "HBO Max"), 1, "m1", meta("The Batman", lengthS = 10600.0))
        m.state(path("com.wbd.stream", "HBO Max"), 1, "m1", meta(""))
        assertEquals("The Batman", m.nowPlaying.value?.title)
    }

    @Test fun nextItemDropsTheLastOnesDetails() {
        val m = mrp()
        m.state(path("com.disney.disneyplus", "Disney+"), 1, "a", meta("Ep A", "Old subtitle", season = 1, episode = 1))
        m.state(path("com.disney.disneyplus", "Disney+"), 1, "b", meta("Ep B"))
        val np = m.nowPlaying.value!!
        assertEquals("Ep B", np.title)
        assertNull(np.subtitle)
        assertNull(np.season)
    }

    @Test fun disneyEpisodeLine() {
        val m = mrp()
        m.state(path("com.disney.disneyplus", "Disney+"), 1, "x", meta("Bluey", line = "S3:E2 Dance Mode"))
        val np = m.nowPlaying.value!!
        assertEquals(3, np.season); assertEquals(2, np.episode)
        assertEquals("Dance Mode", np.subtitle)
    }

    @Test fun anotherAppPlayingBeatsTheCurrentAppPaused() {
        // PR 45: the Apple TV kept Paramount+ as the current app (paused Yellowjackets) while YouTube TV played.
        val m = mrp()
        m.currentApp("com.cbsvideo.app", "Paramount+")
        m.state(path("com.cbsvideo.app", "Paramount+"), 2, "yj", meta("Yellowjackets", season = 3, episode = 1))
        m.state(path("com.google.ios.youtubeunplugged", "YouTube TV"), 1, "live", meta("NBC Sunday Night Football"))
        val np = m.nowPlaying.value!!
        assertEquals("YouTube TV", np.app)
        assertEquals("NBC Sunday Night Football", np.title)
        assertTrue(np.playing)
    }

    @Test fun currentAppPlayingStaysShown() {
        val m = mrp()
        m.currentApp("com.netflix.Netflix", "Netflix")
        m.state(path("com.wbd.stream", "HBO Max"), 2, "old", meta("The Last of Us"))
        m.state(path("com.netflix.Netflix", "Netflix"), 1, "now", meta("Wednesday"))
        assertEquals("Wednesday", m.nowPlaying.value?.title)
    }

    @Test fun nothingTitledAndStoppedShowsNothing() {
        val m = mrp()
        m.state(path("com.apple.TVWatchList"), 0, "x", meta(lengthS = 10.0))
        assertNull(m.nowPlaying.value)
    }

    @Test fun everyKnownAppleTvAppHasAName() {
        // A card with no app name reads "Playing" only; every service's bundle gets its name.
        app.tvremote.core.search.Services.all.forEach { s ->
            assertTrue(s.bundleIds.any { it in APP_NAMES }, "${s.displayName} has no Apple TV app name")
        }
    }
}
