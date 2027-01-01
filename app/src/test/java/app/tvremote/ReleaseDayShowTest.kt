package app.tvremote

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import app.tvremote.core.search.Tmdb
import app.tvremote.devices.DeviceHub
import app.tvremote.ui.HeroEpisode
import app.tvremote.ui.TvRemoteTheme
import app.tvremote.ui.appWords
import app.tvremote.ui.shownOptions
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * The Twin (tv/249037) on the day it came out on Netflix: TMDB had its episodes and its network, but
 * no where-to-watch yet, and its page said "Play on your app" (Jan 1), which no device could open.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xhdpi")
class ReleaseDayShowTest {
    @get:Rule(order = 0) val uiThread = UiThreadRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val hub get() = ApplicationProvider.getApplicationContext<TvRemoteApp>().hub

    /** TMDB's answers for a six-episode show out on [day] on network [network], sold or streaming as [ways] says. */
    private fun tmdb(day: LocalDate, network: Pair<Int, String>, ways: String = ""): Tmdb {
        val eps = (1..6).joinToString { """{"season_number":1,"episode_number":$it,"name":"Episode $it","air_date":"$day"}""" }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val body = when {
                url.encodedPath.endsWith("/watch/providers") -> """{"results":{$ways}}"""
                url.queryParameter("append_to_response")?.startsWith("season/") == true -> """{"season/1":{"episodes":[$eps]}}"""
                url.encodedPath.endsWith("/tv/249037") -> """{"id":249037,"name":"The Twin","status":"Ended","first_air_date":"$day",
                    "${if (day.isAfter(LocalDate.now())) "next" else "last"}_episode_to_air":{"season_number":1,"episode_number":6,"air_date":"$day"},
                    "networks":[{"id":${network.first},"name":"${network.second}"}],"seasons":[{"season_number":1,"air_date":"$day"}]}"""
                else -> """{"results":[]}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        return Tmdb("test", http = http)
    }

    private fun load(t: Tmdb, vararg mine: String) = runBlocking {
        hub.prefs.myServices = mine.toSet()
        hub.myAppsChanged()
        hub.forgetAvailability(null)
        hub.pretendTmdb = t
        hub.library.episodes("tv/249037", null, "The Twin", refresh = true)
    }

    private val yesterday = LocalDate.now().minusDays(1)
    private val netflix = 213 to "Netflix"

    @Test fun playsOnTheAppItCameOutOn() {
        val d = load(tmdb(yesterday, netflix), "netflix", "hbo")
        assertEquals("netflix", (hub.knownAvailability("tv/249037") as DeviceHub.Availability.Streaming).options.single().serviceId)
        assertEquals(6, d.episodes.size)
        d.episodes.forEach { e -> assertEquals("Netflix", e.options.single { it.included }.serviceName); assertTrue(e.pendingLink && e.aired) }
        assertEquals("Netflix", d.streamApp)
        assertFalse(d.notOnYourApps)
        compose.setContent { TvRemoteTheme { HeroEpisode("Start watching", d.episodes.first(), 0) {} } }
        assertEquals(1, shown("Play on Netflix"))
    }

    @Test fun huluShowsOpenInDisneyAndStoresStay() {
        val buy = """"US":{"buy":[{"provider_id":10,"provider_name":"Amazon Video"}]}"""
        val d = load(tmdb(yesterday, 453 to "Hulu", buy), "disney")
        val o = d.episodes.first().options.first()
        assertEquals("disney", o.serviceId)
        assertTrue(o.included && o.viaHulu)
        assertEquals(listOf("disney", "prime"), (hub.knownAvailability("tv/249037") as DeviceHub.Availability.Streaming).options.map { it.serviceId })
    }

    @Test fun whereToWatchWinsOnceItsListed() {
        val d = load(tmdb(yesterday, netflix, """"US":{"flatrate":[{"provider_id":1899,"provider_name":"HBO Max"}]}"""), "netflix", "hbo")
        assertEquals(listOf("hbo"), d.episodes.first().options.map { it.serviceId })
    }

    @Test fun notOutUntilTheAppDropsIt() {
        // A day ahead of every time zone's drop.
        val d = load(tmdb(LocalDate.now().plusDays(2), netflix), "netflix")
        assertTrue(hub.knownAvailability("tv/249037") is DeviceHub.Availability.Coming)
        assertTrue(d.episodes.none { it.aired || it.playable })
    }

    @Test fun withNoAppItSaysSoInsteadOfPlay() {
        val d = load(tmdb(yesterday, 4 to "BBC One"), "netflix")
        assertEquals("the episodes are still listed, to mark watched", 6, d.episodes.count { it.playable && it.aired })
        val ep = d.episodes.first()
        assertFalse(ep.hasApp)
        assertTrue(d.notOnYourApps)
        assertTrue(shownOptions(ep.options, hidePaid = false).isEmpty())
        assertEquals(null, appWords(ep, null))
        compose.setContent { TvRemoteTheme { HeroEpisode("Start watching", ep, 0) {} } }
        assertEquals(1, shown("Not streaming right now"))
        assertEquals(0, shown("Play on", part = true))
    }

    private fun shown(text: String, part: Boolean = false): Int {
        shadowOf(Looper.getMainLooper()).idle(); compose.waitForIdle()
        return compose.onAllNodesWithText(text, substring = part, useUnmergedTree = true).fetchSemanticsNodes().size
    }
}
