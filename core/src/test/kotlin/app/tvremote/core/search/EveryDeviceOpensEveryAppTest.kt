package app.tvremote.core.search

import app.tvremote.core.firetv.FireTv
import app.tvremote.core.googletv.GoogleTvLinks
import app.tvremote.core.roku.RokuLinks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Every streaming app the app knows opens on every kind of player: Apple TV (bundle id),
 * Roku (channel id), Google TV (app link) and Fire TV (package). Adding a service, or changing
 * one device's table, can't leave another device without it. Hulu lives inside Disney+ on
 * Google TV and Fire TV.
 */
class EveryDeviceOpensEveryAppTest {
    private val ids = Services.all.map { it.apiId }

    @Test fun appleTv() = Services.all.forEach { assertTrue(it.bundleIds.isNotEmpty(), "${it.apiId}: no Apple TV bundle") }

    @Test fun roku() = ids.forEach { assertNotNull(RokuLinks.channelIds[it], "$it: no Roku channel") }

    @Test fun googleTv() = ids.forEach { assertNotNull(GoogleTvLinks.appLinks[it], "$it: no Google TV link") }

    @Test fun fireTv() = ids.forEach { assertTrue(FireTv.packages[it].orEmpty().isNotEmpty(), "$it: no Fire TV package") }

    @Test fun huluOpensInDisney() {
        assertEquals(GoogleTvLinks.appLinks["disney"], GoogleTvLinks.appLinks["hulu"])
        assertEquals(FireTv.packages["disney"], FireTv.packages["hulu"])
    }

    @Test fun everyPackageHasAName() {
        // What's on screen gets its app's name, not "Ninja" or "Firebat".
        FireTv.packages.values.flatten().forEach { assertTrue(it in FireTv.names, "Fire TV $it has no name") }
    }

    @Test fun titleLinksOnlyForAppsTheDeviceOpens() {
        GoogleTvLinks.titleLinksWork.forEach { assertNotNull(GoogleTvLinks.appLinks[it], "Google TV: $it") }
        FireTv.titleLinksWork.forEach { assertNotNull(FireTv.packages[it], "Fire TV: $it") }
    }
}
