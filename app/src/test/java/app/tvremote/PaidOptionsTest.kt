package app.tvremote

import app.tvremote.core.search.WatchOption
import app.tvremote.ui.shownOptions
import org.junit.Assert.assertEquals
import org.junit.Test

/** Title pages hide rent/buy/add-ons once one of your apps has the title, and only then. */
class PaidOptionsTest {
    private fun opt(id: String, kind: String, included: Boolean, channel: String? = null) =
        WatchOption(id, id, null, "", kind, if (included) null else "$3.99", included, channel = channel)

    private val netflix = opt("netflix", "subscription", true)
    private val mgmInPrime = opt("prime", "subscription", true, channel = "MGM+")
    private val rent = opt("apple", "rent", false)
    private val buy = opt("apple", "buy", false)
    private val huluAddon = opt("hulu", "addon", false)
    private val notMine = opt("max", "subscription", false)

    @Test fun mineHidesPaid() {
        assertEquals(listOf(netflix), shownOptions(listOf(netflix, rent, buy, huluAddon, notMine), hidePaid = true))
    }

    @Test fun primeChannelCountsAsMine() {
        assertEquals(listOf(mgmInPrime), shownOptions(listOf(mgmInPrime, rent, buy), hidePaid = true))
    }

    @Test fun paidAddonAloneStillShowsEverything() {
        val all = listOf(huluAddon, rent, buy)
        assertEquals(all, shownOptions(all, hidePaid = true))
    }

    @Test fun settingOffListsEverything() {
        val all = listOf(netflix, rent, buy)
        assertEquals(all, shownOptions(all, hidePaid = false))
    }
}
