package app.tvremote.core.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MyAppsTest {
    private val fromBody = """[{"itemType":"show","showType":"series","id":"8","title":"From","streamingOptions":{"us":[
        {"service":{"id":"prime","name":"Prime Video"},"type":"addon","link":"https://www.amazon.com/gp/video/detail/B0X","addon":{"id":"mgmplus","name":"MGM+"}},
        {"service":{"id":"apple","name":"Apple TV"},"type":"buy","link":"https://tv.apple.com/show/from/x","price":{"formatted":"$2.99"}}]}}]"""

    @Test
    fun channelNamesMatchHoweverTheyAreSpelled() {
        assertEquals("mgmplus", MyApps.channelKey("MGM+"))
        assertEquals("mgmplus", MyApps.channelKey("MGM Plus"))
        assertEquals("mgmplus", MyApps.channelKey("MGM Plus Amazon Channel"))
        assertEquals("MGM+", MyApps.primeChannelName("MGM Plus Amazon Channel"))
        assertEquals("Paramount+ with Showtime", MyApps.primeChannelName("Paramount Plus with Showtime Amazon Channel"))
        assertEquals("Starz", MyApps.primeChannelName("Starz Amazon Channel"))
        assertNull(MyApps.primeChannelName("Amazon Prime Video"))
        assertNull(MyApps.primeChannelName("Hallmark Channel"))
    }

    @Test
    fun aPrimeChannelYouGetIsYoursAndPlaysInPrime() {
        val apps = MyApps(setOf("prime", "netflix"), primeChannels = setOf("MGM+"))
        val opts = StreamingSearch("k").parse(fromBody, apps).single().options
        val first = opts.first()
        assertEquals("prime", first.serviceId)
        assertTrue(first.included)
        assertEquals("subscription", first.kind)
        assertEquals("MGM+", first.channel)
        assertEquals("MGM+ channel", first.label)
    }

    @Test
    fun aPrimeChannelYouDontGetStaysAPaidAddon() {
        val opts = StreamingSearch("k").parse(fromBody, MyApps(setOf("prime"))).single().options
        val prime = opts.single { it.serviceId == "prime" }
        assertFalse(prime.included)
        assertEquals("MGM+ add-on", prime.label)
        // Without Prime Video, a ticked channel doesn't count either.
        val noPrime = StreamingSearch("k").parse(fromBody, MyApps(setOf("netflix"), primeChannels = setOf("MGM+"))).single().options
        assertFalse(noPrime.single { it.serviceId == "prime" }.included)
    }

    @Test
    fun yourOrderPicksTheAppWhenATitleIsOnSeveral() {
        val body = """[{"itemType":"show","showType":"series","id":"9","title":"Y","streamingOptions":{"us":[
            {"service":{"id":"netflix","name":"Netflix"},"type":"subscription","link":"https://www.netflix.com/title/1"},
            {"service":{"id":"prime","name":"Prime Video"},"type":"subscription","link":"https://www.amazon.com/gp/video/detail/B1"},
            {"service":{"id":"peacock","name":"Peacock"},"type":"subscription","link":"https://www.peacocktv.com/x"}]}}]"""
        val mine = setOf("netflix", "prime", "peacock")
        val a = StreamingSearch("k").parse(body, MyApps(mine, order = listOf("prime", "peacock", "netflix"))).single().options
        assertEquals(listOf("prime", "peacock", "netflix"), a.map { it.serviceId })
        val b = StreamingSearch("k").parse(body, MyApps(mine, order = listOf("peacock"))).single().options
        // Apps the order doesn't name follow it in the usual order.
        assertEquals(listOf("peacock", "netflix", "prime"), b.map { it.serviceId })
    }

    @Test
    fun huluInDisneyStillWaitsBehindTheTitlesOwnAppWhateverTheOrder() {
        val body = """[{"itemType":"show","showType":"series","id":"6","title":"X","streamingOptions":{"us":[
            {"service":{"id":"disney","name":"Disney+"},"type":"addon","link":"https://www.disneyplus.com/x","addon":{"id":"hulu","name":"Hulu"}},
            {"service":{"id":"paramount","name":"Paramount+"},"type":"subscription","link":"https://www.paramountplus.com/x"}]}}]"""
        val opts = StreamingSearch("k").parse(body, MyApps(setOf("disney", "paramount"), order = listOf("disney", "paramount"))).single().options
        assertEquals(listOf("paramount", "disney"), opts.map { it.serviceId })
    }

    @Test
    fun rankedLeavesOutAppsYouDontHaveAndHulu() {
        val apps = MyApps(setOf("netflix", "prime", "hulu", "disney"), order = listOf("hbo", "prime"))
        assertEquals(listOf("prime", "netflix", "disney"), apps.ranked)
        assertEquals(99, apps.rank("hbo"))
    }

    @Test
    fun tmdbPrimeChannelsUseTheChannelsOwnLogo() {
        val list = Tmdb.primeChannelsOf(
            listOf(
                TmdbProvider(1, "MGM Plus Amazon Channel", "/amz.jpg", 40),
                TmdbProvider(2, "MGM Plus", "/own.jpg", 60),
                TmdbProvider(3, "Starz Amazon Channel", "/starz.jpg", 20),
                TmdbProvider(4, "Netflix", "/n.jpg", 1),
            ),
        )
        assertEquals(listOf("Starz", "MGM+"), list.map { it.name })
        assertEquals("https://image.tmdb.org/t/p/w154/own.jpg", list[1].logo)
        assertEquals(1, list[1].providerId)
    }

    private fun opt(id: String, included: Boolean = true, recording: Boolean = false, hulu: Boolean = false) =
        WatchOption(id, id, Services.byApiId(id), "", if (included) "subscription" else "buy", null, included, recording = recording, throughHulu = hulu)

    @Test
    fun arrangeFollowsYourOrderButLeavesRecordingsWhereTheyAre() {
        val apps = MyApps(setOf("hbo", "paramount", "youtubetv", "disney"), order = listOf("hbo", "paramount", "disney", "youtubetv"))
        assertEquals(listOf("hbo", "paramount"), apps.arrange(listOf(opt("paramount"), opt("hbo"))).map { it.serviceId })
        // A YouTube TV recording put first stays first; the streaming apps after it follow your order.
        val rec = apps.arrange(listOf(opt("youtubetv", recording = true), opt("paramount"), opt("hbo")))
        assertEquals(listOf("youtubetv", "hbo", "paramount"), rec.map { it.serviceId })
        // YouTube TV's own on-demand ranks like any app.
        assertEquals(listOf("hbo", "youtubetv"), apps.arrange(listOf(opt("youtubetv"), opt("hbo"))).map { it.serviceId })
        // Hulu-in-Disney+ waits behind a title's own app; paid options stay last.
        val h = apps.arrange(listOf(opt("apple", included = false), opt("disney", hulu = true), opt("paramount")))
        assertEquals(listOf("paramount", "disney", "apple"), h.map { it.serviceId })
    }
}
