package app.tvremote

import app.tvremote.core.search.ImageSet
import app.tvremote.core.search.PayWay
import app.tvremote.core.search.SearchHit
import app.tvremote.core.search.Show
import app.tvremote.core.search.VerticalImage
import app.tvremote.devices.CardFacts
import app.tvremote.ui.cardName
import app.tvremote.ui.posterCaption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** What the line under a poster says: what's new, how to pay, what kind of movie, or a name the poster lacks. */
class PosterCaptionTest {
    private val today = LocalDate.of(2026, 12, 23)
    private fun show(title: String = "X", premiered: String? = null) = Show("tv/1", title, showType = "series", premiered = premiered, imageSet = ImageSet(VerticalImage(w360 = "https://image.tmdb.org/t/p/w342/a.jpg")))
    private fun movie(title: String = "X", kind: String? = null) = Show("movie/1", title, showType = "movie", kind = kind, imageSet = ImageSet(VerticalImage(w360 = "https://image.tmdb.org/t/p/w342/a.jpg")))
    private val bare = CardFacts.Entry(bare = listOf("a.jpg"))
    private fun says(show: Show, date: String? = null, season: Int? = null, facts: CardFacts.Entry? = null, pay: PayWay = PayWay.NONE) =
        posterCaption(SearchHit(show, emptyList(), date, season), facts, pay, today).words

    @Test fun shows() {
        assertEquals("Season 6", says(show(), "2026-12-24", 6))
        assertEquals("New show", says(show(), "2026-12-24"))
        assertEquals("New show", says(show(premiered = "2026-12-04"), facts = CardFacts.Entry(seasons = 1)))
        assertEquals("4 seasons", says(show(premiered = "2022-11-13"), facts = CardFacts.Entry(seasons = 4)))
        assertEquals("1 season", says(show(premiered = "2024-03-21"), facts = CardFacts.Entry(seasons = 1)))
        assertEquals("Show", says(show(premiered = "2022-11-13")))
    }

    @Test fun movies() {
        assertEquals("Adventure", says(movie(kind = "Adventure")))
        assertEquals("Movie", says(movie()))
        assertEquals("Rent now", says(movie(kind = "Comedy"), "2026-12-25", pay = PayWay.RENT))
        assertEquals("Buy now", says(movie(kind = "Comedy"), "2026-12-25", pay = PayWay.BUY))
        assertEquals("Rent or buy", says(movie(kind = "Comedy"), "2026-12-25", pay = PayWay.LATER))
        assertTrue(posterCaption(SearchHit(movie(), emptyList()), null, PayWay.RENT, today).gold)
    }

    @Test fun theaters() {
        val hit = SearchHit(movie("Digger", "Comedy"), emptyList(), "2027-01-15", theaters = true)
        assertEquals("Theaters", posterCaption(hit, bare, PayWay.NONE).words)
    }

    @Test fun postersWithoutAName() {
        assertEquals("Gabriel Iglesias", says(movie("Gabriel Iglesias: Lone Star Fluffy", "Comedy"), facts = bare))
        assertEquals("Paying matters more", "Rent now", says(movie("Digger", "Comedy"), facts = bare, pay = PayWay.RENT))
        assertEquals("Paradise S3", says(show("Paradise"), "2027-01-20", 3, bare))
        assertEquals("No room for both", "Season 5", says(show("Mayor of Kingstown"), "2027-01-14", 5, bare))
        assertEquals("Another poster of it has no name, this one does", "Comedy", says(movie("Digger", "Comedy"), facts = CardFacts.Entry(bare = listOf("b.jpg"))))
        assertEquals("Too long to fit", "Drama", says(movie("The Assassination of Jesse James", "Drama"), facts = bare))
    }

    @Test fun names() {
        assertEquals("Mission: Cross 2", cardName("Mission: Cross 2"))
        assertEquals("Gabriel Iglesias", cardName("Gabriel Iglesias: Lone Star Fluffy"))
        assertEquals(null, cardName("Adhure Hum Adhure Tum"))
    }
}
