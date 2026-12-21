package app.tvremote.devices

import app.tvremote.core.search.Services
import app.tvremote.core.search.WatchOption
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * How Play reaches a title on the Apple TV, app by app, as tested on Ryan's Apple TV: Netflix
 * ignores title links (search), Paramount+ and Peacock play through the Apple TV app's page,
 * Hulu titles open on their Disney+ page (the Apple TV app only when none is found), and every
 * other app takes its own link.
 * Shows and movies take the same route.
 */
class AppleTvRoutesTest {
    private fun opt(id: String, viaHulu: Boolean = false) =
        WatchOption(id, Services.byApiId(id)?.displayName ?: id, Services.byApiId(id), "https://x/$id", "subscription", null, true, viaHulu)

    @Test fun eachApp() {
        val expected = mapOf(
            "netflix" to Route.SEARCH,
            "paramount" to Route.APPLE_TV_APP,
            "peacock" to Route.APPLE_TV_APP,
            "hbo" to Route.DIRECT,
            "disney" to Route.DIRECT,
            "apple" to Route.DIRECT,
            "prime" to Route.DIRECT,
            "youtube" to Route.DIRECT,
            "youtubetv" to Route.DIRECT,
            "hulu" to Route.DIRECT,
        )
        assertEquals(Services.all.map { it.apiId }.toSet(), expected.keys)
        expected.forEach { (id, route) -> assertEquals(id, route, routeFor(opt(id))) }
    }

    @Test fun huluTitlesOpenAsDisneyTitles() {
        val o = app.tvremote.core.search.DisneyLinks.asDisney(opt("hulu", viaHulu = true), "https://www.disneyplus.com/browse/entity-1")
        assertEquals(Route.DIRECT, routeFor(o))
    }

    @Test fun huluTitlesWithNoDisneyPageGoThroughTheAppleTvApp() = assertEquals(Route.APPLE_TV_APP, routeFor(opt("hulu", viaHulu = true)))
}
