package app.tvremote.core.search

import kotlin.test.Test
import kotlin.test.assertEquals

class StreamingSearchTest {
    private val body = """
    [{"itemType":"show","showType":"series","id":"1","title":"Severance","overview":"o","firstAirYear":2022,
      "imageSet":{"verticalPoster":{"w360":"https://img/p.jpg"}},
      "streamingOptions":{"us":[
        {"service":{"id":"apple","name":"Apple TV"},"type":"subscription","link":"https://tv.apple.com/us/show/severance/umc.cmc.1srk2goyh2q2zdxcx605w8vtx"},
        {"service":{"id":"prime","name":"Prime Video"},"type":"buy","link":"https://www.amazon.com/x"}
      ]}},
     {"itemType":"show","showType":"movie","id":"2","title":"Some Movie","overview":"","releaseYear":2020,"streamingOptions":{}}]
    """

    @Test
    fun listsEveryOptionWithMySubscriptionsFirst() {
        val hits = StreamingSearch("k").parse(body, setOf("apple", "prime", "netflix"))
        assertEquals("Severance", hits[0].show.title)
        assertEquals(listOf("apple" to true, "prime" to false), hits[0].options.map { it.serviceId to it.included })
        assertEquals("Buy", hits[0].other.single().label)
        assertEquals(2022, hits[0].show.year)
        assertEquals("https://img/p.jpg", hits[0].show.poster)
        assertEquals(0, hits[1].options.size)
    }

    @Test
    fun huluTitlesGoThroughDisneyPlus() {
        val only = """[{"itemType":"show","showType":"series","id":"3","title":"Shogun","streamingOptions":{"us":[
            {"service":{"id":"hulu","name":"Hulu"},"type":"subscription","link":"https://www.hulu.com/series/x"}]}}]"""
        val opt = StreamingSearch("k").parse(only, setOf("disney")).single().options.single()
        assertEquals("disney", opt.serviceId)
        assertEquals(true, opt.included && opt.viaHulu)

        val both = """[{"itemType":"show","showType":"series","id":"4","title":"Shogun","streamingOptions":{"us":[
            {"service":{"id":"hulu","name":"Hulu"},"type":"subscription","link":"https://www.hulu.com/series/x"},
            {"service":{"id":"disney","name":"Disney+"},"type":"subscription","link":"https://www.disneyplus.com/series/x"}]}}]"""
        val opts = StreamingSearch("k").parse(both, setOf("disney")).single().options
        assertEquals(listOf("disney" to false), opts.map { it.serviceId to it.viaHulu })
    }

    @Test
    fun findsInstalledAppsByBundleOrName() {
        val installed = mapOf("com.wbd.stream" to "HBO Max", "com.example.peacock" to "Peacock")
        assertEquals("com.wbd.stream", Services.resolveBundle(Services.byApiId("hbo")!!, installed))
        assertEquals("com.example.peacock", Services.resolveBundle(Services.byApiId("peacock")!!, installed))
        assertEquals(null, Services.resolveBundle(Services.byApiId("netflix")!!, installed))
    }

    @Test
    fun ranksPopularCloseMatchesFirst() {
        fun show(id: String, title: String, year: Int, rating: Int) =
            Show(id = id, title = title, showType = "series", firstAirYear = year, rating = rating)
        val search = StreamingSearch("k")
        val byTitle = listOf(
            show("1", "The Office Party Massacre", 2001, 31),
            show("2", "Office Girls", 2011, 60),
            show("3", "The Office", 2005, 89),
        )
        val popular = listOf(show("3", "The Office", 2005, 89), show("4", "The Office (Australia)", 2024, 70))
        val ids = search.rank("the office", byTitle, popular, MyApps(emptySet())).map { it.show.id }
        assertEquals("3", ids.first())
        assertEquals(true, "4" in ids)
        assertEquals("1", ids.last())
    }

    @Test
    fun otherDisneyAddonsAreNotDisneyTitles() {
        // Dexter: Resurrection: on Paramount+, and also sold as the Paramount+ with Showtime add-on
        // inside Hulu/Disney+. It must play on Paramount+, never "Play on Disney+".
        val body = """[{"itemType":"show","showType":"series","id":"5","title":"Dexter: Resurrection","streamingOptions":{"us":[
            {"service":{"id":"disney","name":"Disney+"},"type":"addon","link":"https://www.disneyplus.com/x","addon":{"id":"paramountplusshowtime","name":"Paramount+ with Showtime"}},
            {"service":{"id":"paramount","name":"Paramount+"},"type":"subscription","link":"https://www.paramountplus.com/x"}]}}]"""
        val opts = StreamingSearch("k").parse(body, setOf("disney", "paramount")).single().options
        assertEquals("paramount", opts.first().serviceId)
        assertEquals(listOf("paramount"), opts.filter { it.included }.map { it.serviceId })
        assertEquals("addon", opts.single { it.serviceId == "disney" }.kind)
    }

    @Test
    fun huluAddonInDisneyCountsAsDisneyButLosesToTheTitlesOwnApp() {
        val body = """[{"itemType":"show","showType":"series","id":"6","title":"X","streamingOptions":{"us":[
            {"service":{"id":"disney","name":"Disney+"},"type":"addon","link":"https://www.disneyplus.com/x","addon":{"id":"hulu","name":"Hulu"}},
            {"service":{"id":"paramount","name":"Paramount+"},"type":"subscription","link":"https://www.paramountplus.com/x"}]}}]"""
        val opts = StreamingSearch("k").parse(body, setOf("disney", "paramount")).single().options
        assertEquals(listOf("paramount" to true, "disney" to true), opts.map { it.serviceId to it.included })
    }

    @Test
    fun huluIsAlwaysDisneyEvenWhenHuluIsPicked() {
        val body = """[{"itemType":"show","showType":"series","id":"7","title":"Futurama","streamingOptions":{"us":[
            {"service":{"id":"hulu","name":"Hulu"},"type":"subscription","link":"https://www.hulu.com/series/f"}]}}]"""
        val opt = StreamingSearch("k").parse(body, setOf("disney", "hulu")).single().options.single()
        assertEquals("disney" to true, opt.serviceId to opt.included)
        assertEquals(true, opt.viaHulu)
    }

    @Test
    fun huluChannelAddonIsNotDisney() {
        // Dexter: Resurrection, build 287: the Paramount+ with Showtime add-on sold inside Hulu
        // showed as "Play on Disney+ · Hulu in Disney+".
        val body = """[{"itemType":"show","showType":"series","id":"8","title":"Dexter: Resurrection","streamingOptions":{"us":[
            {"service":{"id":"paramount","name":"Paramount+"},"type":"subscription","link":"https://www.paramountplus.com/x"},
            {"service":{"id":"hulu","name":"Hulu"},"type":"addon","link":"https://www.hulu.com/x","addon":{"id":"paramountplusshowtime","name":"Paramount+ with Showtime"}}]}}]"""
        val opts = StreamingSearch("k").parse(body, setOf("disney", "paramount")).single().options
        assertEquals(listOf("paramount"), opts.filter { it.included }.map { it.serviceId })
        val addon = opts.single { it.serviceId != "paramount" }
        assertEquals("addon" to false, addon.kind to addon.included)
        assertEquals(false, addon.viaHulu)
    }
}
