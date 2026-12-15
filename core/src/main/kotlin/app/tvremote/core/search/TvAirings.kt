package app.tvremote.core.search

import java.time.LocalDate

/**
 * TV broadcasts you can record on YouTube TV, and when a network show streams.
 *
 * YouTube TV has no API (no lineup, no recordings), so the app keeps your channel list
 * itself, starting from the base plan. Anything that airs on one of those channels can be
 * recorded (YouTube TV's Add records every airing). TMDB says which network a show airs on
 * and the broadcast date; that's matched against your list here.
 */
object TvAirings {
    /**
     * The channels in Ryan's YouTube TV lineup (every channel in his live guide, Dec 2026: Bay Area
     * locals, the base plan and sports add-ons), as TMDB names networks. A starting point he edits in Settings.
     * Sports-only and news-only channels are kept too: they cost nothing and lineups change.
     */
    val baseChannels: List<String> = listOf(
        // Locals: ABC 7, KPIX 5, NBC 11, FOX 2, KRON, KQED/KVIE, Telemundo 48.
        "ABC", "CBS", "NBC", "FOX", "The CW", "PBS", "Telemundo",
        "Adult Swim", "AMC", "Animal Planet", "BBC America", "BET", "Bravo", "Cartoon Network", "CMT",
        "Comedy Central", "Cozi TV", "Discovery", "Disney Channel", "Disney Junior", "Disney XD", "E!",
        "Food Network", "Freeform", "FX", "FXX", "FXM", "HGTV", "IFC", "Investigation Discovery", "MTV",
        "National Geographic", "Nat Geo Wild", "Nickelodeon", "Oxygen", "Paramount Network", "Pop",
        "Smithsonian Channel", "Start TV", "Comet", "SundanceTV", "Syfy", "TBS", "TCM", "TLC", "TNT",
        "Travel Channel", "truTV", "TV Land", "USA Network", "VH1", "WE tv",
        "BBC News", "CNBC", "CNN", "Fox News", "HLN", "MSNBC",
        "ACC Network", "Big Ten Network", "CBS Sports Network", "ESPN", "ESPN2", "ESPNews", "ESPNU",
        "FS1", "FS2", "Golf Channel", "NBA TV", "NFL Network", "NBC Sports Bay Area", "NBC Sports California",
        "SEC Network",
        // In his guide but hidden from it (the ticks only choose what the guide shows).
        "Hallmark Channel", "Hallmark Family", "Hallmark Mystery", "Magnolia Network", "Game Show Network",
        "ION", "OWN", "Bounce", "MTV2", "Nick Jr.", "TeenNick", "Nicktoons", "BET Her", "MTV Classic",
        "Univision", "UniMás", "Galavision", "Fox Business", "NewsNation", "ABC News Live", "NBC News Now",
        "Scripps News", "Localish", "The Weather Channel", "Fox Weather", "C-SPAN",
    )

    /**
     * A name reduced for matching: case, spaces and punctuation don't count, a leading "The" and a
     * trailing "Network" are dropped, and "+" stays meaningful so "Paramount+" (a streamer) never
     * matches "Paramount Network". "USA Network" = "USA", "The CW" = "CW", "E!" = "E".
     */
    fun normalize(name: String): String {
        var n = name.trim().lowercase().replace("+", " plus ").replace("&", " and ")
        n = n.removePrefix("the ")
        n = n.replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (n.endsWith(" network") && n.length > " network".length + 1) n = n.removeSuffix(" network")
        return n.replace(" ", "").let { aliases[it] ?: it }
    }

    /** Names TMDB and YouTube TV spell differently. */
    private val aliases = mapOf(
        "msnow" to "msnbc",
        "sundance" to "sundancetv",
        "wetv" to "we",
        "natgeo" to "nationalgeographic",
        "nationalgeographicchannel" to "nationalgeographic",
        "historychannel" to "history",
        "id" to "investigationdiscovery",
        "discoverychannel" to "discovery",
        "syfychannel" to "syfy",
        "scifi" to "syfy",
        "cartoonnetworkadultswim" to "adultswim",
        "natgeowild" to "nationalgeographicwild",
        "fs1" to "foxsports1",
        "fs2" to "foxsports2",
        "btn" to "bigten",
        "bigtennetwork" to "bigten",
        "turnerclassicmovies" to "tcm",
        "cozi" to "cozitv",
        "comettv" to "comet",
        "starttv" to "start",
        "foxnewschannel" to "foxnews",
        "cbssports" to "cbssportsnetwork",
        "hallmarkmoviesandmysteries" to "hallmarkmystery",
        "hallmarkmoviesmysteries" to "hallmarkmystery",
        "hallmarkdrama" to "hallmarkfamily",
        "oprahwinfreynetwork" to "own",
        "gsn" to "gameshow",
        "ionmedia" to "ion",
        "iontelevision" to "ion",
    )

    /** The first of [networks] (as TMDB names it) that's one of [channels], or null. */
    fun channelFor(networks: List<String>, channels: Collection<String>): String? {
        if (networks.isEmpty() || channels.isEmpty()) return null
        val mine = channels.map(::normalize).toSet()
        return networks.firstOrNull { normalize(it) in mine }
    }

    /**
     * Where a network's new episodes usually stream the next day, by app id (Hulu counts as
     * Disney+). A rule of thumb from the networks' usual deals, so it's only ever shown as
     * "usually", and never replaces a real streaming date.
     */
    private val nextDay = mapOf(
        "nbc" to "peacock", "bravo" to "peacock", "usa" to "peacock", "syfy" to "peacock", "e" to "peacock", "oxygen" to "peacock",
        "abc" to "disney", "fox" to "disney", "fx" to "disney", "fxx" to "disney", "freeform" to "disney",
        "cbs" to "paramount", "comedycentral" to "paramount",
    )

    /**
     * True when a show on [networks] usually streams the day after it airs on one of [apps] (the
     * apps TMDB says it's on): NBC on Peacock, ABC or FX on Hulu, CBS on Paramount+.
     */
    /**
     * The app a network show streams on the next day (Peacock for NBC), when it's one of [apps]:
     * that's the app to name and play, even if the catalog lists another app first.
     */
    fun partnerApp(networks: List<String>, apps: Collection<String>): String? {
        val have = apps.toSet()
        return networks.firstNotNullOfOrNull { n ->
            nextDay[normalize(n)]?.let { app -> app.takeIf { it in have } ?: "hulu".takeIf { app == "disney" && it in have } }
        }
    }

    fun streamsNextDay(networks: List<String>, apps: Collection<String>): Boolean {
        val have = apps.map { if (it == "hulu") "disney" else it }.toSet()
        return networks.any { nextDay[normalize(it)]?.let { app -> app in have } == true }
    }

    /**
     * How one episode can be watched, given its TV broadcast and its streaming date.
     * [channel]: the YouTube TV channel it airs on, or null when it isn't on one of yours.
     * [recorded]: you record this show on YouTube TV.
     */
    data class Ways(
        /** The date the app treats as "out": the soonest way you can actually watch it. */
        val outDate: LocalDate?,
        /** Show the YouTube TV line (it airs on your channel sooner than it streams, or only there). */
        val onYouTubeTv: Boolean,
        /** Play goes to YouTube TV first (a recording you have, out before it streams). */
        val playOnYouTubeTv: Boolean,
    )

    /**
     * [tvDate]: TMDB's broadcast date. [streamDate]: when it streams on one of your apps (null when
     * it doesn't). The YouTube TV line shows when the broadcast comes first, or the show doesn't
     * stream on your apps at all. Only a show you record counts as out on its broadcast day: one
     * you don't record that only airs on TV has no coming date (you couldn't watch it then).
     */
    fun ways(
        tvDate: LocalDate?, streamDate: LocalDate?, streams: Boolean, channel: String?, recorded: Boolean,
        today: LocalDate = LocalDate.now(),
    ): Ways {
        val sooner = channel != null && tvDate != null && (!streams || streamDate == null || tvDate.isBefore(streamDate))
        val useTv = sooner && recorded
        val tvOnlyUnrecorded = sooner && !recorded && !streams && tvDate!!.isAfter(today)
        return Ways(
            outDate = when {
                useTv -> tvDate
                tvOnlyUnrecorded -> null
                streams -> streamDate ?: tvDate
                else -> tvDate
            },
            onYouTubeTv = sooner,
            playOnYouTubeTv = useTv,
        )
    }
}
