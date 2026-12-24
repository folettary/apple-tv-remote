package app.tvremote.core.shuffle

import kotlin.math.abs

/**
 * Follows one shuffled episode from the moment its link goes to the TV until it's over, from
 * nothing but what the TV reports every second or so. Kept apart from the devices so every rule
 * here can be tested with a made-up evening of TV.
 *
 * Three things make it harder than "position reached the length":
 *  - after the link goes, the TV keeps reporting the OLD episode for a few seconds;
 *  - most streaming apps start their own next episode, often before the end;
 *  - a Fire TV (and Netflix on a Roku) never says how long the episode is. The listed running
 *    time is only a rough guide, so it never cuts an episode off: the app moving on does.
 */
class EpisodeWatch(
    private val sentAt: Long,
    /** What was on when the link went, if anything. */
    private val before: Look? = null,
) {
    /** One answer from the TV. [name] is whatever tells one episode from the next, when the TV says. */
    data class Look(
        val at: Long, val app: String? = null, val name: String? = null, val positionMs: Long? = null,
        /** The length the TV itself reports; null when it doesn't (never a listed running time). */
        val durationMs: Long? = null, val paused: Boolean = false,
    )

    enum class Stage {
        /** The link is on its way; the old episode may still be showing. */
        OPENING,
        PLAYING,
        /** The last seconds: [Now.leftMs] to go. */
        ENDING,
        /** Finished ([Now.why]): time for the next one. */
        OVER,
        /** Probably finished, but only a guess: offer the next one, don't take the TV. */
        MAYBE_OVER,
        /** Something else is on. It isn't ours to interrupt. */
        SOMETHING_ELSE,
    }

    enum class Why { REACHED_END, APP_WENT_ON, STOPPED }

    data class Now(val stage: Stage, val why: Why? = null, val leftMs: Long? = null)

    /** When the new episode was first seen playing, and where it started (an app may resume it midway). */
    var startedAt: Long? = null; private set
    var startedPositionMs: Long? = null; private set
    /** How far it got, and the length the TV gave. */
    var lastPositionMs: Long? = null; private set
    var lengthMs: Long? = null; private set

    private var lastAt = 0L
    private var app: String? = null
    private var name: String? = null
    private var gaps = 0
    private var nothingSince: Long? = null
    private var changeSince: Long? = null
    private var stillSince: Long? = null

    /** The app it plays in, as the TV names it. */
    val appName: String? get() = app

    /** Is the TV still on what was playing when the link went? */
    val waiting: Boolean get() = startedAt == null

    /** [look]: the TV's answer, null when nothing is playing. [listedMs]: the listed running time, if known. */
    fun see(look: Look?, now: Long, listedMs: Long? = null): Now {
        if (startedAt == null) {
            if (look == null) { gaps++; return Now(Stage.OPENING) }
            if (look.paused || isOld(look)) return Now(Stage.OPENING)
            startedAt = now; startedPositionMs = look.positionMs
            app = look.app; name = look.name
            keep(look, now)
            return Now(Stage.PLAYING)
        }
        val length = lengthMs ?: listedMs
        if (look == null) {
            changeSince = null
            val since = nothingSince ?: now.also { nothingSince = it }
            // One missed answer is nothing. Nothing on for a while right at the end: it finished.
            if (now - since < QUIET_MS || !nearEnd(length)) return Now(Stage.PLAYING)
            return if (lengthMs != null && reached(lengthMs!!, now) ) Now(Stage.OVER, Why.STOPPED) else Now(Stage.MAYBE_OVER)
        }
        nothingSince = null
        // A commercial reports its own short length. It says nothing about the episode.
        if (isAd(look, listedMs)) return Now(Stage.PLAYING)

        val otherApp = app != null && look.app != null && !look.app.equals(app, ignoreCase = true)
        if (startedAt!! + SETTLE_MS > now) {
            // Names arrive in pieces just after the start ("Family Guy", then "Family Guy · S4 E1").
            if (!otherApp && look.name != null) name = look.name
            if (app == null) app = look.app
        }
        val renamed = !sameName(name, look.name)
        val last = lastPositionMs
        val wentBack = last != null && look.positionMs != null && look.positionMs < NEW_START_MS && last - look.positionMs > NEW_START_MS
        if (otherApp || renamed || (wentBack && nearEnd(length))) {
            val since = changeSince ?: now.also { changeSince = it }
            if (now - since < CONFIRM_MS) return Now(Stage.PLAYING)
            return if (!otherApp && nearEnd(length)) Now(Stage.OVER, Why.APP_WENT_ON) else Now(Stage.SOMETHING_ELSE)
        }
        changeSince = null
        if (name == null) name = look.name
        keep(look, now)

        val pos = look.positionMs ?: return Now(Stage.PLAYING)
        lengthMs?.let { d ->
            val left = d - pos
            return when {
                left <= (if (look.paused) 2_000 else LEAD_MS) -> Now(Stage.OVER, Why.REACHED_END)
                left <= ENDING_MS && !look.paused -> Now(Stage.ENDING, leftMs = left - LEAD_MS)
                else -> Now(Stage.PLAYING)
            }
        }
        // No real length: stuck right around the listed end usually means an "Up next" screen.
        if (look.paused && listedMs != null && pos >= listedMs - 60_000) {
            val since = stillSince ?: now.also { stillSince = it }
            if (now - since > 20_000) return Now(Stage.MAYBE_OVER)
        } else stillSince = null
        return Now(Stage.PLAYING)
    }

    private fun keep(look: Look, now: Long) {
        look.positionMs?.let { lastPositionMs = it; lastAt = now }
        look.durationMs?.takeIf { it > 0 }?.let { lengthMs = it }
    }

    /** The old episode carrying on: same app, same name, and right where it would be by now. */
    private fun isOld(look: Look): Boolean {
        val b = before ?: return false
        if (gaps >= 2) return false
        if (b.app != null && look.app != null && !b.app.equals(look.app, ignoreCase = true)) return false
        if (!sameName(b.name, look.name)) return false
        val was = b.positionMs; val at = look.positionMs
        // Nothing to tell them apart by (or the old one had only just begun as well): give the link time to land.
        if (was == null || at == null || was < SAME_PLACE_MS) return look.at - sentAt < BLIND_WAIT_MS
        val expected = was + if (b.paused) 0 else look.at - b.at
        return abs(at - expected) < SAME_PLACE_MS || abs(at - was) < SAME_PLACE_MS
    }

    private fun isAd(look: Look, listedMs: Long?): Boolean {
        val d = look.durationMs?.takeIf { it > 0 } ?: return false
        // The listing can be far off (a double episode), so only something plainly too short is an ad.
        return d < maxOf(AD_MS, minOf((listedMs ?: 0) / 3, LONGEST_AD_MS))
    }

    private fun nearEnd(length: Long?): Boolean {
        val p = lastPositionMs ?: return false
        return if (length != null) p >= length * 8 / 10 else p >= UNKNOWN_LONG_ENOUGH_MS
    }

    /** Where it would be by now had it kept playing is at the end. */
    private fun reached(length: Long, now: Long) = (lastPositionMs ?: 0) + (now - lastAt) >= length - 5_000

    private fun sameName(a: String?, b: String?): Boolean =
        a.isNullOrBlank() || b.isNullOrBlank() || a.startsWith(b, ignoreCase = true) || b.startsWith(a, ignoreCase = true)

    companion object {
        /** Jump this long before the end, so the app's own next episode doesn't get in first. */
        const val LEAD_MS = 6_000L
        const val ENDING_MS = 26_000L
        private const val CONFIRM_MS = 3_000L
        private const val QUIET_MS = 6_000L
        private const val SETTLE_MS = 30_000L
        private const val SAME_PLACE_MS = 5_000L
        private const val BLIND_WAIT_MS = 8_000L
        private const val NEW_START_MS = 150_000L
        private const val AD_MS = 150_000L
        private const val LONGEST_AD_MS = 6 * 60_000L
        private const val UNKNOWN_LONG_ENOUGH_MS = 15 * 60_000L
    }
}
