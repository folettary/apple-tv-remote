package app.tvremote.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.tvremote.devices.SavedTitle
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An update must never lose what's saved on the phone. Rooms, houses and My List are read with
 * "if it doesn't parse, start empty", so a new field without a default, or a renamed one, would
 * silently wipe every room (and its pairing) or the whole of My List on the next build.
 * These read data in the oldest shape each one has had, for every device kind, shows and movies.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedSetupSurvivesUpdatesTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun stored(key: String, value: String) =
        ctx.getSharedPreferences("tvremote", Context.MODE_PRIVATE).edit().putString(key, value).commit()

    @Test fun roomsFromTheFirstBuildWithRoomsStillRead() {
        // Only the fields the first rooms build wrote: one of each kind.
        stored("extra_tvs", """[
            {"id":"r1","kind":"roku","name":"Bedroom","ip":"192.168.1.20","serial":"X00000ABCDEF"},
            {"id":"r2","kind":"googletv","name":"Office","ip":"192.168.1.21","serial":"Hisense-123._androidtvremote2._tcp"},
            {"id":"r3","kind":"firetv","name":"Basement","ip":"192.168.1.22","serial":"G070VM1234","model":"AFTMM"},
            {"id":"r4","kind":"room","name":"Kitchen","ip":""}
        ]""")
        val rooms = Prefs(ctx).extraTvs
        assertEquals(listOf("roku", "googletv", "firetv", "room"), rooms.map { it.kind })
        assertEquals("Bedroom", rooms[0].name)
        assertEquals("192.168.1.22", rooms[2].ip)
        assertTrue(rooms.all { it.house == HOME })
    }

    @Test fun roomsWrittenByANewerBuildStillRead() {
        // Going back a build (or a field added later): unknown fields are skipped, not fatal.
        stored("extra_tvs", """[{"id":"r1","kind":"roku","name":"Bedroom","ip":"10.0.0.2","futureField":{"a":1}}]""")
        assertEquals("Bedroom", Prefs(ctx).extraTvs.single().name)
    }

    @Test fun everyRoomFieldSurvivesSaving() {
        val p = Prefs(ctx)
        val rooms = listOf(
            TvEntry("r1", "roku", "Bedroom", "10.0.0.2", serial = "S", inputLabels = mapOf("InputHDMI2" to "Xbox"), cecVolume = true, cecPowerOff = false, cecPowerOn = true, isTv = false, house = "cabin"),
            TvEntry("r2", "googletv", "Office", "10.0.0.3", serial = "svc", mac = "aa:bb"),
            TvEntry("r3", "firetv", "Basement", "10.0.0.4", serial = "G07", model = "AFTMM", cecVolume = false, offKey = 26, remoteToken = "tok"),
        )
        p.extraTvs = rooms
        assertEquals(rooms, Prefs(ctx).extraTvs)
    }

    @Test fun vizioPairingIsKeptPerRoomAndGoesWithTheRoom() {
        val p = Prefs(ctx)
        val den = p.devices("r9")
        den.vizioHost = "192.168.1.40:7345"; den.vizioToken = "Zmy0sr8nbk"; den.vizioName = "Den TV"; den.vizioModel = "V505-J09"
        val again = Prefs(ctx).devices("r9")
        assertEquals("192.168.1.40:7345", again.vizioHost)
        assertEquals("Zmy0sr8nbk", again.vizioToken)
        // Another room, and the Living Room's original keys, see nothing of it.
        assertEquals(null, Prefs(ctx).living.vizioToken)
        assertEquals(null, Prefs(ctx).devices("r8").vizioToken)
        again.clear()
        assertEquals(null, Prefs(ctx).devices("r9").vizioToken)
        assertEquals(null, Prefs(ctx).devices("r9").vizioHost)
    }

    @Test fun lgPairingIsKeptPerRoomAndGoesWithTheRoom() {
        val p = Prefs(ctx)
        val office = p.devices("r7")
        office.lgHost = "192.168.1.41"; office.lgKey = "8f1c0a"; office.lgName = "Office TV"; office.lgModel = "OLED55C1PUB"
        office.lgMacs = listOf("a8:23:fe:01:02:03", "a8:23:fe:04:05:06")
        val again = Prefs(ctx).devices("r7")
        assertEquals("192.168.1.41", again.lgHost)
        assertEquals("8f1c0a", again.lgKey)
        assertEquals(listOf("a8:23:fe:01:02:03", "a8:23:fe:04:05:06"), again.lgMacs)
        // Another room, the Living Room and a Vizio in the same room see nothing of it.
        assertEquals(null, Prefs(ctx).living.lgKey)
        assertEquals(null, Prefs(ctx).devices("r8").lgKey)
        assertEquals(null, again.vizioToken)
        again.clear()
        assertEquals(null, Prefs(ctx).devices("r7").lgKey)
        assertEquals(emptyList<String>(), Prefs(ctx).devices("r7").lgMacs)
    }

    @Test fun housesFromBeforeNetworksStillRead() {
        stored("houses", """[{"id":"home","name":"Home"},{"id":"cabin","name":"Cabin"}]""")
        val h = Prefs(ctx).houses
        assertEquals(listOf("Home", "Cabin"), h.map { it.name })
        assertTrue(h.all { it.networks.isEmpty() })
    }

    @Test fun noHousesMeansOneHome() = assertEquals(listOf(House(HOME, "Home")), Prefs(ctx).houses)

    @Test fun myListFromTheOldestShapeStillReads() {
        // My List as the earliest builds saved it: a show with watched marks and a movie.
        val json = Json { ignoreUnknownKeys = true }
        val old = """[
            {"id":"tv/95396","title":"Severance","isSeries":true,"year":2022,"watched":["S1E1","S1E2"]},
            {"id":"movie/693134","title":"Dune: Part Two","year":2024},
            {"id":"tv/1","title":"Bare minimum"}
        ]"""
        val list = json.decodeFromString<List<SavedTitle>>(old)
        assertEquals(3, list.size)
        assertEquals(setOf("S1E1", "S1E2"), list[0].watched)
        assertFalse(list[1].isSeries)
        assertEquals(0, list[0].numbering) // old numbering, so marks get moved to TMDB's once
    }

    @Test fun myListRoundTripsEveryField() {
        val json = Json { ignoreUnknownKeys = true }
        val t = SavedTitle("tv/1667", "Saturday Night Live", imdbId = "tt0072562", isSeries = true, year = 1975,
            // A fixed time: addedAt defaults to "now", which isn't written out, so reading it back gives a later now.
            addedAt = 1_797_788_320_624L,
            watched = setOf("S51E1"), aliases = setOf("old/1"), numbering = 1, parked = mapOf("S1E1" to "Pilot"), recordsOnYttv = true)
        assertEquals(t, json.decodeFromString<List<SavedTitle>>(json.encodeToString(listOf(t))).single())
    }
}
