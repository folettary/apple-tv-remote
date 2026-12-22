package app.tvremote.ui

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/** What the trees and the lawn are doing. */
internal enum class Season { SPRING, SUMMER, FALL, WINTER }

/** How the house is dressed: one of the seasons, or a day worth decorating for (in its season's yard). */
internal enum class HouseLook(val id: String, val label: String, private val own: Season?) {
    SPRING("spring", "Spring", Season.SPRING),
    SUMMER("summer", "Summer", Season.SUMMER),
    FALL("fall", "Fall", Season.FALL),
    WINTER("winter", "Winter", Season.WINTER),
    NEW_YEAR("newyear", "New Year's", Season.WINTER),
    GAME_DAY("game", "Super Bowl Sunday", Season.WINTER),
    VALENTINE("valentine", "Valentine's Day", Season.WINTER),
    ST_PATRICK("patrick", "St. Patrick's Day", Season.SPRING),
    EASTER("easter", "Easter", Season.SPRING),
    JULY_4("july4", "Fourth of July", Season.SUMMER),
    HALLOWEEN("halloween", "Halloween", Season.FALL),
    THANKSGIVING("thanksgiving", "Thanksgiving", Season.FALL),
    CHRISTMAS("christmas", "Christmas", Season.WINTER),
    BIRTHDAY("birthday", "Birthday", null);

    /** Whose yard it is: a birthday is in whatever season it falls. */
    fun season(date: LocalDate) = own ?: seasonOn(date)

    companion object { fun byId(id: String?) = entries.firstOrNull { it.id == id } }
}

internal fun seasonOn(date: LocalDate): Season = when (date.monthValue) {
    12, 1, 2 -> Season.WINTER
    in 3..5 -> Season.SPRING
    in 6..8 -> Season.SUMMER
    else -> Season.FALL
}

internal fun easter(year: Int): LocalDate {
    val a = year % 19; val b = year / 100; val c = year % 100
    val h = (19 * a + b - b / 4 - (8 * b + 13) / 25 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val n = h + l - 7 * ((a + 11 * h + 22 * l) / 451) + 114
    return LocalDate.of(year, n / 31, n % 31 + 1)
}

private fun nth(year: Int, month: Int, day: DayOfWeek, n: Int) = LocalDate.of(year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, day))

/** The look for [date]. Your birthday comes first, then one-day events, then the weeks around a holiday, then the season. */
internal fun houseLook(date: LocalDate, birthday: MonthDay? = null): HouseLook {
    val y = date.year
    fun on(m: Int, d: Int) = LocalDate.of(y, m, d)
    val thanks = nth(y, 11, DayOfWeek.THURSDAY, 4)
    val easter = easter(y)
    return when {
        // Feb 29 is Feb 28 in the years without one.
        birthday != null && date == birthday.atYear(y) -> HouseLook.BIRTHDAY
        date == on(12, 31) || date == on(1, 1) -> HouseLook.NEW_YEAR
        date == nth(y, 2, DayOfWeek.SUNDAY, 2) -> HouseLook.GAME_DAY
        date in on(2, 8)..on(2, 14) -> HouseLook.VALENTINE
        date in easter.minusDays(7)..easter -> HouseLook.EASTER
        date in on(3, 11)..on(3, 17) -> HouseLook.ST_PATRICK
        date in on(7, 1)..on(7, 4) -> HouseLook.JULY_4
        date in on(10, 15)..on(10, 31) -> HouseLook.HALLOWEEN
        date in thanks.minusDays(7)..thanks -> HouseLook.THANKSGIVING
        date > thanks && date <= on(12, 26) -> HouseLook.CHRISTMAS
        else -> when (seasonOn(date)) {
            Season.SPRING -> HouseLook.SPRING
            Season.SUMMER -> HouseLook.SUMMER
            Season.FALL -> HouseLook.FALL
            Season.WINTER -> HouseLook.WINTER
        }
    }
}

/** The middle of the US time zones, near enough for a sky; the app never asks where you are. */
private val ZonePlaces = mapOf(
    "America/Los_Angeles" to (37.0 to -120.0), "America/Denver" to (39.7 to -105.0), "America/Boise" to (43.6 to -116.2), "America/Phoenix" to (33.4 to -112.1),
    "America/Chicago" to (38.0 to -92.0), "America/New_York" to (39.0 to -78.0), "America/Detroit" to (42.3 to -83.0),
    "America/Anchorage" to (61.2 to -149.9), "Pacific/Honolulu" to (21.3 to -157.9),
)

/** Sunrise and sunset, in minutes after midnight on [zone]'s clock. */
internal fun sunTimes(date: LocalDate, zone: ZoneId): Pair<Float, Float> {
    val noon = date.atTime(12, 0).atZone(zone)
    val (lat, lon) = ZonePlaces[zone.id] ?: (40.0 to zone.rules.getStandardOffset(noon.toInstant()).totalSeconds / 240.0)
    val n = date.dayOfYear
    val tilt = asin(0.39779 * sin(2 * PI * (n - 80.5) / 365.25 + 0.0334 * sin(2 * PI * (n - 3) / 365.25)))
    val phi = lat * PI / 180
    val b = 2 * PI * (n - 81) / 364
    val equation = 9.87 * sin(2 * b) - 7.53 * cos(b) - 1.5 * sin(b)
    // The sun's top edge, bent up by the air: 0.833 degrees below the horizon.
    val c = (sin(-0.833 * PI / 180) - sin(phi) * sin(tilt)) / (cos(phi) * cos(tilt))
    val half = acos(c.coerceIn(-0.98, 0.98)) * 720 / PI
    val mid = 720 - equation - 4 * lon + noon.offset.totalSeconds / 60.0
    return (mid - half).toFloat() to (mid + half).toFloat()
}

/** 0 and 1 are a new moon, 0.5 a full one. */
internal fun moonPhase(at: Instant): Float {
    val days = (at.epochSecond - 947_182_440L) / 86_400.0 / 29.530588
    return (days - floor(days)).toFloat()
}

/** One moment at the house: how it's dressed, and the light it stands in. */
internal class HouseMoment(val now: ZonedDateTime, val look: HouseLook) {
    val season = look.season(now.toLocalDate())
    val snow get() = season == Season.WINTER
    val moon = moonPhase(now.toInstant())
    /** Up in the sky: the sun, or by night the moon. */
    val sunUp: Boolean
    val morning: Boolean
    /** How far along its way across, 0 to 1. */
    val way: Float
    /** 1 at noon, 0 at sunrise and sunset, -1 in the middle of the night. */
    val height: Float
    /** 0 in the dark, 1 in full daylight. */
    val day: Float
    /** The orange around sunrise and sunset. */
    val warm: Float

    init {
        val (rise, set) = sunTimes(now.toLocalDate(), now.zone)
        val min = now.hour * 60 + now.minute + now.second / 60f
        sunUp = min in rise..set
        morning = min < (rise + set) / 2
        way = (if (sunUp) (min - rise) / (set - rise) else (min - set).mod(1440f) / (1440f - set + rise)).coerceIn(0f, 1f)
        height = sin(PI.toFloat() * way) * if (sunUp) 1 else -1
        day = easeBetween(-0.16f, 0.3f, height)
        warm = exp(-((height - 0.03f) / 0.17f).let { it * it })
    }
    val dark get() = 1f - day

    /** Words on the lawn: dark on snow in daylight, white otherwise. */
    val darkWords get() = snow && day > 0.3f

    /** A color that's [day] in daylight and [night] in the dark, warmed when the sun is low. */
    fun tone(day: Int, night: Int): Int {
        val v = mix(night, day, this.day)
        return if (warm > 0.02f) mix(v, 0xff9a5a, 0.45f * 0.7f * warm) else v
    }

    /** The sky at its top, middle and horizon. */
    fun sky(): List<Int> {
        val low = if (morning) MorningSky else EveningSky
        return List(3) { i -> mix(mix(NightSky[i], DaySky[i], day), low[i], warm * 0.92f) }
    }
}

private val NightSky = intArrayOf(0x0a0e22, 0x171c3b, 0x2a3157)
private val DaySky = intArrayOf(0x1d66ad, 0x4b9bd6, 0xa9dcf3)
private val MorningSky = intArrayOf(0x3d4684, 0xc5749c, 0xffc18c)
private val EveningSky = intArrayOf(0x2f2c68, 0xb34a78, 0xff9a52)

/** From [a] to [b], both 0xRRGGBB. */
internal fun mix(a: Int, b: Int, t: Float): Int {
    fun part(shift: Int): Int {
        val x = (a shr shift) and 255; val y = (b shr shift) and 255
        return (x + (y - x) * t).toInt().coerceIn(0, 255) shl shift
    }
    return part(16) or part(8) or part(0)
}

internal fun easeBetween(a: Float, b: Float, v: Float): Float { val t = ((v - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
