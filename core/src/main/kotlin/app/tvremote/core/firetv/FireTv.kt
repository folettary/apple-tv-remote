package app.tvremote.core.firetv

import app.tvremote.core.adb.AdbConnection

/** Android key codes, as the Fire TV's `input keyevent` takes them. */
object FtvKey {
    const val HOME = 3
    const val BACK = 4
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val ENTER = 66
    const val DEL = 67
    const val MENU = 82
    const val SEARCH = 84
    const val MEDIA_PLAY_PAUSE = 85
    const val MEDIA_NEXT = 87
    const val MEDIA_PREVIOUS = 88
    const val MEDIA_REWIND = 89
    const val MEDIA_FAST_FORWARD = 90
    const val VOLUME_MUTE = 164
    const val SETTINGS = 176
    const val SLEEP = 223
    const val WAKEUP = 224
}

/** What one look at the Fire TV says: awake or asleep, and the app (and its screen) in front. */
data class FireTvState(
    val awake: Boolean?,
    val app: String?,
    val activity: String? = null,
    /** The screensaver is up: it swallows the next key press (and covers any app opened under it). */
    val dreaming: Boolean = false,
)

/** Something playing or paused on the Fire TV, from its media sessions. */
data class FireTvPlaying(
    val app: String,
    val playing: Boolean,
    val positionMs: Long?,
    /** When [positionMs] was true, in the phone's clock. */
    val positionAtMs: Long,
    val title: String?,
    val subtitle: String?,
)

/** Fire TV specifics: commands, the streaming apps' packages, links and what the device reports. */
object FireTv {
    /** One look at power and the app in front, as a single shell command. */
    const val STATE_COMMAND =
        "dumpsys power | grep -m1 mWakefulness=; dumpsys activity activities | grep -m1 -E 'mResumedActivity|ResumedActivity'"

    /** Media sessions plus the device's clock, so positions can be carried forward. */
    const val PLAYING_COMMAND = "dumpsys media_session; echo __UPTIME__; cat /proc/uptime"

    fun keyCommand(codes: List<Int>): String = "input keyevent " + codes.joinToString(" ")

    /** Printed by [wakeIfDreamingCommand] when it had to wake the Fire TV from its screensaver. */
    const val WOKE_MARK = "__WOKE__"

    /**
     * Wakes the Fire TV from its screensaver, if it's showing, then waits a moment for it to go.
     * The screensaver eats the first key it gets (and anything sent while it fades out), so this
     * goes in front of key presses and launches; with it, a press does what it says. Toolbox on
     * older Fire OS can't sleep for a fraction of a second, so it falls back to one second there.
     */
    fun wakeIfDreamingCommand(): String =
        "if dumpsys power | grep -qE 'mWakefulness=(Dreaming|Dozing)'; then input keyevent ${FtvKey.WAKEUP}; " +
            "sleep 0.7 2>/dev/null || sleep 1; echo $WOKE_MARK; fi; "

    /** Keys the screensaver doesn't swallow (the system handles them first), so they never need a wake. */
    val passThroughKeys = setOf(
        FtvKey.VOLUME_UP, FtvKey.VOLUME_DOWN, FtvKey.VOLUME_MUTE, FtvKey.POWER, FtvKey.SLEEP, FtvKey.WAKEUP,
    )
    fun longPressCommand(code: Int): String = "input keyevent --longpress $code"

    /**
     * `input text` for [text]: only plain characters survive, and a space has to be sent as %s.
     * Characters it can't type are dropped.
     */
    fun textCommand(text: String): String? {
        val plain = text.filter { it.code in 32..126 }.replace("%", "")
        if (plain.isBlank()) return null
        val clean = plain.replace(" ", "%s")
        return "input text " + AdbConnection.quote(clean)
    }

    /** Opens an app's launcher screen. */
    fun launchCommand(pkg: String): String =
        "monkey -p ${AdbConnection.quote(pkg)} -c android.intent.category.LAUNCHER 1"

    /** Ways to open an app, tried in order until it's on screen. */
    fun launchCommands(pkg: String): List<String> =
        (if (pkg == PRIME) PRIME_ACTIVITIES.map { "am start -n $it" } else emptyList()) + listOf(
            launchCommand(pkg),
            "monkey -p ${AdbConnection.quote(pkg)} -c android.intent.category.LEANBACK_LAUNCHER 1",
        )

    /**
     * Asks the Fire TV which screen opens [pkg] from its home row (LAUNCHER, then
     * LEANBACK_LAUNCHER). Read with [parseComponents].
     */
    fun resolveLauncherCommand(pkg: String): String {
        val q = AdbConnection.quote(pkg)
        return "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $q; " +
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER $q"
    }

    /** "package/activity" lines in a command's output (a leading "." in the activity means the package). */
    fun parseComponents(out: String): List<String> =
        out.lineSequence().map { it.trim() }
            .filter { Regex("^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$").matches(it) }
            .map { c -> val (p, a) = c.split('/', limit = 2); if (a.startsWith(".")) "$p/$p$a" else c }
            .distinct().toList()

    /** Asks the Fire TV which screen of [pkg] takes [url] (read with [parseComponents]). */
    fun resolveViewCommand(url: String, pkg: String): String =
        "cmd package resolve-activity --brief -a android.intent.action.VIEW -d ${AdbConnection.quote(url)} ${AdbConnection.quote(pkg)}"

    /**
     * The forms of a title link to offer the app, most likely first. A Prime Video title (gti)
     * also goes as its primevideo.com and watch.amazon.com pages, since Fire OS versions differ in
     * which their Prime app claims.
     */
    fun linkVariants(url: String): List<String> {
        val gti = app.tvremote.core.googletv.PrimeLinks.gti(url) ?: return listOf(url)
        return listOf(
            url,
            app.tvremote.core.googletv.PrimeLinks.appLink(gti),
            "https://www.primevideo.com/detail/$gti",
            "https://watch.amazon.com/detail?gti=$gti",
        ).distinct()
    }

    /** Packages that look like Prime Video, whatever this Fire OS version calls it. */
    fun looksLikePrime(pkg: String): Boolean =
        pkg == PRIME || Regex("avod|primevideo|amazonvideo|firebat", RegexOption.IGNORE_CASE).containsMatchIn(pkg)

    /** Ways to open [url] in [pkg], tried in order. Prime Video only takes links through its routing activity. */
    fun viewCommands(url: String, pkg: String?): List<String> =
        if (pkg == PRIME) listOf(viewCommand(url, pkg)) + PRIME_ACTIVITIES.map { "am start -a android.intent.action.VIEW -d ${AdbConnection.quote(url)} -n $it" }
        else listOf(viewCommand(url, pkg))

    /** Opens [url] in the app [pkg] (or whichever app claims it, without one). */
    fun viewCommand(url: String, pkg: String?): String = when (pkg) {
        // Netflix's TV app wants its own activity and source tag to go straight to a title.
        NETFLIX -> "am start -n com.netflix.ninja/.MainActivity -a android.intent.action.VIEW -d ${AdbConnection.quote(url)} -f 0x10808000 -e source 30"
        null -> "am start -a android.intent.action.VIEW -d ${AdbConnection.quote(url)}"
        else -> "am start -a android.intent.action.VIEW -d ${AdbConnection.quote(url)} -p ${AdbConnection.quote(pkg)}"
    }

    /** True when `am start` or `monkey` printed that it didn't work. */
    fun failed(output: String): Boolean =
        output.contains("Error", ignoreCase = false) || output.contains("No activities found") ||
            output.contains("unable to resolve", ignoreCase = true) || output.contains("Exception")

    const val NETFLIX = "com.netflix.ninja"

    /** Prime Video on Fire TV is part of the system (not a separate app). */
    const val PRIME = "com.amazon.firebat"

    /** Prime Video's link handler: the newer name first, then the one older Fire OS uses. */
    val PRIME_ACTIVITIES = listOf(
        "com.amazon.firebat/com.amazon.firebatcore.deeplink.DeepLinkRoutingActivity",
        "com.amazon.firebat/com.amazon.firebat.deeplink.DeepLinkRoutingActivity",
    )

    /** Fire TV app packages for each service (Streaming Availability id), most likely first. Hulu goes to Disney+. */
    val packages: Map<String, List<String>> = mapOf(
        "netflix" to listOf(NETFLIX),
        "hbo" to listOf("com.wbd.stream", "com.hbo.hbonow"),
        "apple" to listOf("com.apple.atve.amazon.appletv"),
        "disney" to listOf("com.disney.disneyplus"),
        "hulu" to listOf("com.disney.disneyplus"),
        "paramount" to listOf("com.cbs.ott"),
        "peacock" to listOf("com.peacocktv.peacockandroid"),
        "prime" to listOf(PRIME, "com.amazon.amazonvideo.livingroom", "com.amazon.avod"),
        "youtubetv" to listOf("com.amazon.firetv.youtube.tv", "com.google.android.youtube.tvunplugged"),
        "youtube" to listOf("com.amazon.firetv.youtube", "com.google.android.youtube.tv"),
    )

    /** App names by package, to name what's on screen. */
    val names: Map<String, String> = mapOf(
        NETFLIX to "Netflix",
        "com.wbd.stream" to "HBO Max",
        "com.hbo.hbonow" to "HBO Max",
        "com.apple.atve.amazon.appletv" to "Apple TV",
        "com.disney.disneyplus" to "Disney+",
        "com.cbs.ott" to "Paramount+",
        "com.peacocktv.peacockandroid" to "Peacock",
        "com.amazon.avod" to "Prime Video",
        "com.amazon.amazonvideo.livingroom" to "Prime Video",
        "com.amazon.firebat" to "Prime Video",
        "com.amazon.firetv.youtube.tv" to "YouTube TV",
        "com.google.android.youtube.tvunplugged" to "YouTube TV",
        "com.amazon.firetv.youtube" to "YouTube",
        "com.google.android.youtube.tv" to "YouTube",
        "com.hulu.plus" to "Hulu",
        "com.amazon.tv.launcher" to "Home",
        "com.amazon.tv.settings.v2" to "Settings",
        "com.amazon.tv.settings" to "Settings",
        "com.amazon.cloud9" to "Silk Browser",
        "com.plexapp.android" to "Plex",
        "com.spotify.tv.android" to "Spotify",
        "tv.pluto.android" to "Pluto TV",
        "com.tubitv" to "Tubi",
        "com.sling" to "Sling TV",
        "com.philo.philo" to "Philo",
        "com.fubo.firetv.screen" to "Fubo",
        "com.espn.score_center" to "ESPN",
        "com.pbs.video" to "PBS",
        "com.amazon.imdb.tv.android.app" to "Freevee",
    )

    /** Services whose Fire TV app goes straight to the title from its link. */
    val titleLinksWork = setOf("netflix", "disney", "apple")

    /** A readable name for any package: known ones by name, others from the package's last part. */
    fun appName(pkg: String): String = names[pkg] ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }

    /** Marketing names for Fire TV model codes (ro.product.model). */
    fun modelName(model: String?): String = when (model?.uppercase()) {
        null, "" -> "Fire TV"
        "AFTM" -> "Fire TV Stick (1st gen)"
        "AFTT" -> "Fire TV Stick (2nd gen)"
        "AFTSSS" -> "Fire TV Stick (3rd gen)"
        "AFTSS" -> "Fire TV Stick Lite"
        "AFTMM" -> "Fire TV Stick 4K"
        "AFTKA" -> "Fire TV Stick 4K Max"
        "AFTKM" -> "Fire TV Stick 4K (2nd gen)"
        "AFTKRT" -> "Fire TV Stick 4K Max (2nd gen)"
        "AFTR" -> "Fire TV Cube (2nd gen)"
        "AFTGAZL" -> "Fire TV Cube (3rd gen)"
        "AFTA" -> "Fire TV Cube"
        "AFTB", "AFTS" -> "Fire TV"
        else -> if (model.startsWith("AFT")) "Fire TV" else model
    }

    /** Reads [STATE_COMMAND]'s output. */
    fun parseState(out: String): FireTvState {
        val wake = Regex("mWakefulness=(\\w+)").find(out)?.groupValues?.get(1)
        val awake = when (wake) {
            null -> null
            "Awake", "Dreaming", "Dozing" -> true // the screensaver counts as on
            else -> false
        }
        val m = Regex("u0 ([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)").find(out)
        return FireTvState(
            awake, m?.groupValues?.get(1), m?.let { it.groupValues[1] + "/" + it.groupValues[2] },
            dreaming = wake == "Dreaming" || wake == "Dozing",
        )
    }

    /**
     * Reads [PLAYING_COMMAND]'s output: the session that's playing (or else paused), preferring
     * the app in front. [nowMs] is the phone's clock when the answer came back.
     */
    fun parsePlaying(out: String, front: String?, nowMs: Long = System.currentTimeMillis()): FireTvPlaying? {
        val (sessions, clock) = out.split("__UPTIME__", limit = 2).let { it[0] to it.getOrNull(1) }
        val uptimeMs = clock?.trim()?.split(' ')?.firstOrNull()?.toDoubleOrNull()?.let { (it * 1000).toLong() }
        val blocks = sessions.split(Regex("\\n\\s*package=")).drop(1)
        data class S(val pkg: String, val active: Boolean, val state: Int, val pos: Long?, val speed: Double, val updated: Long?, val desc: String?)
        val list = blocks.mapNotNull { b ->
            val pkg = b.lineSequence().first().trim()
            val st = Regex("state=PlaybackState \\{state=(\\d+)").find(b)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            S(
                pkg = pkg,
                active = Regex("active=true").containsMatchIn(b),
                state = st,
                pos = Regex("[{ ,]position=(-?\\d+)").find(b)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it >= 0 },
                speed = Regex("speed=(-?[\\d.]+)").find(b)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0,
                updated = Regex("updated=(\\d+)").find(b)?.groupValues?.get(1)?.toLongOrNull(),
                desc = Regex("description=([^\\n]*)").find(b)?.groupValues?.get(1)?.trim(),
            )
        }
        // 3 = playing; 2 = paused; 6 = buffering (counts as playing). Only the app on screen
        // counts: an app left paused in the background (after sleep, or Home) isn't playing anything.
        val candidates = list.filter { (it.state == 3 || it.state == 2 || it.state == 6) && (front == null || it.pkg == front) }
        val pick = candidates.sortedWith(
            compareByDescending<S> { it.pkg == front }.thenByDescending { it.state != 2 }.thenByDescending { it.active },
        ).firstOrNull() ?: return null
        val playing = pick.state != 2
        // Carry the position forward from when the app last reported it.
        val pos = pick.pos?.let { p ->
            val since = if (playing && uptimeMs != null && pick.updated != null && pick.updated in 1..uptimeMs) uptimeMs - pick.updated else 0L
            p + (since * (if (pick.speed > 0) pick.speed else 1.0)).toLong()
        }
        // "Title, Subtitle, Description", with "null" for the missing ones.
        val parts = pick.desc?.split(", ")?.map { it.trim() }?.map { if (it == "null") null else it.ifBlank { null } }.orEmpty()
        return FireTvPlaying(
            app = appName(pick.pkg),
            playing = playing,
            positionMs = pos,
            positionAtMs = nowMs,
            title = parts.getOrNull(0),
            subtitle = parts.getOrNull(1),
        )
    }
}
