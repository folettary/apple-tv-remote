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
}
