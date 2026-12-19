package app.tvremote.core.search

import kotlin.test.Test
import kotlin.test.assertEquals

/** Blade Runner 2099's episodes showed "Play on Prime Video" twice (Dec 15). */
class OneEachAppTest {
    private fun opt(id: String, kind: String = "subscription", url: String = "https://x/$id/$kind", included: Boolean = true, channel: String? = null, recording: Boolean = false) =
        WatchOption(id, Services.byApiId(id)?.displayName ?: id, Services.byApiId(id), url, kind, null, included, channel = channel, recording = recording)

    @Test fun twoWaysIntoPrimeAreOnePlay() {
        val l = oneEachApp(listOf(opt("prime", url = ""), opt("prime", "free"), opt("netflix")))
        assertEquals(listOf("prime", "netflix"), l.map { it.serviceId })
        assertEquals("https://x/prime/free", l.first().url) // the one with a link
    }

    @Test fun aChannelAPaidWayAndARecordingStaySeparate() {
        val l = listOf(opt("prime"), opt("prime", channel = "MGM+"), opt("prime", "buy", included = false), opt("youtubetv", recording = true), opt("youtubetv"))
        assertEquals(l, oneEachApp(l))
    }

    @Test fun saListingPrimeTwiceGivesOneButton() {
        val body = """[{"itemType":"show","showType":"series","id":"9","title":"T","streamingOptions":{"us":[
            {"service":{"id":"prime","name":"Prime Video"},"type":"subscription","link":"https://www.amazon.com/gp/video/detail/A"},
            {"service":{"id":"prime","name":"Prime Video"},"type":"free","link":"https://www.amazon.com/gp/video/detail/B"}]}}]"""
        val opts = StreamingSearch("k").parse(body, MyApps(setOf("prime"))).single().options
        assertEquals(1, opts.count { it.included })
    }
}
