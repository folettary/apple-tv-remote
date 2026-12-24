package app.tvremote.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import app.tvremote.core.search.PayWay
import app.tvremote.core.search.SearchHit
import app.tvremote.devices.CardFacts
import app.tvremote.devices.DeviceHub
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What the line under a poster says on Discover and Coming soon, in full and as [short] as it gets. [gold]: it's about paying. */
internal data class PosterCaption(val words: String, val short: String = words, val gold: Boolean = false)

/** A series that began this recently is a "New show". */
private const val NEW_SHOW_DAYS = 90L

/** The longest name that fits under a poster, and the longest that fits with its season ("Paradise S3"). */
private const val NAME_FITS = 16
private const val NAME_AND_SEASON_FITS = 10

/** How paying reads under a poster, the same on Discover, Coming soon and My List. Null when there's nothing to say, or only the $ says it. */
internal fun payWords(pay: PayWay): PosterCaption? = when (pay) {
    PayWay.RENT -> PosterCaption("Rent now", "Rent", gold = true)
    PayWay.BUY -> PosterCaption("Buy now", "Buy", gold = true)
    PayWay.LATER -> PosterCaption("Rent or buy", "Rent", gold = true)
    PayWay.NONE, PayWay.OTHER -> null
}

/**
 * The thing worth knowing that the poster doesn't show: that you can pay for a movie now, a new
 * season or a new show, how many seasons there are, or what kind of movie it is. When the poster has
 * no name on it, its name goes there instead, if it fits.
 */
internal fun posterCaption(hit: SearchHit, facts: CardFacts.Entry?, pay: PayWay, today: LocalDate = LocalDate.now()): PosterCaption {
    val show = hit.show
    if (hit.theaters) return PosterCaption("Theaters")
    payWords(pay)?.let { return it }
    // Here for one episode: which one says more than how many seasons there are.
    hit.episode?.let { return PosterCaption(it.code) }
    val name = if (facts?.isBare(show.poster) == true) cardName(show.title) else null
    val season = hit.season
    if (name != null && season == null) return PosterCaption(name)
    if (name != null && name.length <= NAME_AND_SEASON_FITS) return PosterCaption("$name S$season")
    if (season != null) return PosterCaption("Season $season", "S$season")
    if (!show.isSeries) return PosterCaption(show.kind ?: "Movie", if (show.kind == "Documentary") "Doc" else show.kind ?: "Movie")
    val began = show.premiered?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
    val seasons = facts?.seasons
    return when {
        hit.releaseDate != null || (began != null && ChronoUnit.DAYS.between(began, today) in 0..NEW_SHOW_DAYS) -> PosterCaption("New show", "New")
        seasons != null -> PosterCaption(if (seasons == 1) "1 season" else "$seasons seasons")
        else -> PosterCaption("Show")
    }
}

/** A title as it fits under a poster: whole, or the part before its subtitle ("Gabriel Iglesias"). Null when neither fits. */
internal fun cardName(title: String): String? =
    title.takeIf { it.length <= NAME_FITS } ?: title.split(": ", " - ", " – ").first().takeIf { it.length <= NAME_FITS }

/**
 * The line under a poster on Discover and Coming soon: [posterCaption], its apps, and the check when
 * it's in My List. A movie you can pay for before it reaches your app reads in that order: "Rent
 * now", an arrow, the app.
 */
@Composable
internal fun HitLine(hub: DeviceHub, hit: SearchHit, inList: Boolean) {
    val show = hit.show
    val facts by produceState(hub.knownFacts(show.id), show.id) { value = hub.cardFacts(show.id) }
    // Only movies: a series' older seasons being for sale says nothing about the new one.
    val known = when {
        show.isSeries -> PayWay.NONE
        hit.pay != null -> hit.pay
        hit.releaseDate == null && hit.options.isNotEmpty() -> PayWay.of(hit.options)
        else -> hub.knownAvailability(show.id)?.let(DeviceHub::payWay)
    }
    val pay by produceState(known ?: PayWay.NONE, show.id, known) {
        value = known ?: runCatching { hub.availability(show.id, show.imdbId) }.getOrNull()?.let(DeviceHub::payWay) ?: PayWay.NONE
    }
    // What's looked up a moment later fades in, instead of the words jumping.
    Crossfade(posterCaption(hit, facts, pay) to (pay == PayWay.OTHER), animationSpec = tween(220), label = "caption") { (says, coin) ->
        PosterLine(
            says.words, short = says.short, gold = says.gold, apps = hit.included, inList = inList, theaters = hit.theaters,
            paidKnown = coin, paid = if (coin) ({ PaidStamp(inFoot = true) }) else null,
        )
    }
}
