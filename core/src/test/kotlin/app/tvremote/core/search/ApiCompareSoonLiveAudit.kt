package app.tvremote.core.search

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import kotlin.test.Test

/**
 * Analysis only (scratch branch): compares TMDB and TVmaze episode data on real shows, checks
 * unreleased-show coverage both ways, and prints what TMDB's where-to-watch offers as links/logos.
 * Runs only where TMDB_TOKEN is set. Never fails; writes build/api-compare.txt.
 */
class ApiCompareSoonLiveAudit {
    private val http = OkHttpClient.Builder().callTimeout(java.time.Duration.ofSeconds(30)).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val out = StringBuilder()
    private var tmdbCalls = 0
    private var mazeCalls = 0
    private fun log(s: String) { out.appendLine(s); println(s) }

    private fun fetch(url: String, token: String? = null): JsonElement? {
        repeat(5) { attempt ->
            val b = Request.Builder().url(url).header("accept", "application/json")
            if (token != null) b.header("Authorization", "Bearer $token")
            val r = runCatching {
                http.newCall(b.build()).execute().use { resp ->
                    when {
                        resp.code == 429 -> { Thread.sleep(2000L * (attempt + 1)); null }
                        resp.code == 404 -> return JsonNull
                        !resp.isSuccessful -> { log("HTTP ${resp.code} $url"); return null }
                        else -> json.parseToJsonElement(resp.body!!.string())
                    }
                }
            }.getOrNull()
            if (r != null) return r
        }
        return null
    }

    private fun tmdb(path: String, token: String, vararg p: Pair<String, String>): JsonElement? {
        tmdbCalls++
        val url = "https://api.themoviedb.org/3/$path".toHttpUrl().newBuilder().apply { p.forEach { addQueryParameter(it.first, it.second) } }.build()
        return fetch(url.toString(), token)
    }

    private fun maze(path: String): JsonElement? {
        mazeCalls++
        Thread.sleep(550) // 20 calls per 10 s
        return fetch("https://api.tvmaze.com/$path")
    }

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonObject?.s(k: String): String? = (this?.get(k) as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content?.takeIf { it.isNotBlank() && it != "null" }
    private fun JsonObject?.i(k: String): Int? = s(k)?.toIntOrNull()
    private fun JsonObject?.arr(k: String): JsonArray? = this?.get(k) as? JsonArray

    data class Ep(val season: Int, val number: Int, val date: String?, val still: Boolean, val summary: Boolean, val name: String?, val airtime: String? = null, val stamp: String? = null)

    private fun tmdbSeries(id: Int, token: String): Pair<JsonObject?, List<Ep>> {
        val base = tmdb("tv/$id", token, "append_to_response" to "external_ids").obj() ?: return null to emptyList()
        val seasons = base.arr("seasons")?.mapNotNull { it.obj().i("season_number") }?.filter { it > 0 } ?: emptyList()
        val eps = mutableListOf<Ep>()
        // append_to_response takes up to 20 items: one call for up to 20 seasons.
        seasons.chunked(20).forEach { chunk ->
            val r = tmdb("tv/$id", token, "append_to_response" to chunk.joinToString(",") { "season/$it" }).obj()
            chunk.forEach { sn ->
                val so = r?.get("season/$sn").obj()
                so.arr("episodes")?.forEach { e ->
                    val o = e.obj()
                    eps += Ep(sn, o.i("episode_number") ?: 0, o.s("air_date"), o.s("still_path") != null, o.s("overview") != null, o.s("name"))
                }
            }
        }
        return base to eps
    }

    private fun mazeEps(mazeId: Int): List<Ep> = (maze("shows/$mazeId/episodes") as? JsonArray)?.mapNotNull { e ->
        val o = e.obj()
        val n = o.i("number") ?: return@mapNotNull null // specials
        Ep(o.i("season") ?: 0, n, o.s("airdate"), o?.get("image").obj() != null, o.s("summary") != null, o.s("name"), o.s("airtime"), o.s("airstamp"))
    } ?: emptyList()

    @Test
    fun compareTmdbAndTvMaze() {
        val token = System.getenv("TMDB_TOKEN")?.takeIf { it.isNotBlank() } ?: return
        val today = LocalDate.now()
        log("API COMPARE run $today")

        // ---------- 1. Episode data on real shows (a spread of services and release styles)
        val shows = listOf(
            "Futurama", "South Park", "Saturday Night Live", "Stranger Things", "Wednesday", "Severance",
            "Slow Horses", "The Last of Us", "The Pitt", "The Boys", "Reacher", "Andor", "The Bear",
            "Abbott Elementary", "Poker Face", "Tulsa King", "Bluey", "The Simpsons", "Only Murders in the Building",
            "Squid Game", "The White Lotus", "Shrinking", "Landman", "Fallout", "Paradise",
        )
        var totT = 0; var totM = 0; var both = 0; var dateSame = 0; var dateDiff1 = 0; var dateDiffMore = 0; var stillT = 0; var stillM = 0
        var onlyT = 0; var onlyM = 0; var webNoTime = 0; var webEps = 0
        for (name in shows) {
            val hit = tmdb("search/tv", token, "query" to name).obj().arr("results")?.firstOrNull().obj()
            val tid = hit.i("id")
            if (tid == null) { log("SHOW $name: TMDB not found"); continue }
            val (base, tEps) = tmdbSeries(tid, token)
            val imdb = base?.get("external_ids").obj().s("imdb_id")
            val lookup = imdb?.let { maze("lookup/shows?imdb=$it").obj() } ?: maze("singlesearch/shows?q=${java.net.URLEncoder.encode(name, "UTF-8")}").obj()
            val mid = lookup.i("id")
            if (mid == null) { log("SHOW $name: TVmaze not found (imdb=$imdb)"); continue }
            val web = lookup?.get("webChannel").obj()
            val outlet = web?.s("name") ?: lookup?.get("network").obj()?.s("name")
            val mEps = mazeEps(mid)
            val tMap = tEps.associateBy { it.season to it.number }
            val mMap = mEps.associateBy { it.season to it.number }
            val keys = tMap.keys + mMap.keys
            var same = 0; var d1 = 0; var dMore = 0; val diffs = mutableListOf<String>()
            for (k in keys) {
                val t = tMap[k]; val m = mMap[k]
                if (t != null && m != null) {
                    both++
                    val td = t.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    val md = m.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    when {
                        td == md -> same++
                        td != null && md != null && kotlin.math.abs(td.toEpochDay() - md.toEpochDay()) == 1L -> { d1++; if (diffs.size < 4) diffs += "S${k.first}E${k.second} tmdb=$td maze=$md" }
                        else -> { dMore++; if (diffs.size < 4) diffs += "S${k.first}E${k.second} tmdb=$td maze=$md" }
                    }
                } else if (t != null) onlyT++ else onlyM++
            }
            dateSame += same; dateDiff1 += d1; dateDiffMore += dMore
            totT += tEps.size; totM += mEps.size
            stillT += tEps.count { it.still }; stillM += mEps.count { it.still }
            if (web != null) { webEps += mEps.size; webNoTime += mEps.count { it.airtime.isNullOrBlank() } }
            val tNext = tEps.filter { it.date != null && it.date >= today.toString() }.minByOrNull { it.date!! }
            val mNext = mEps.filter { it.date != null && it.date >= today.toString() }.minByOrNull { it.date!! }
            val tSeasons = tEps.groupBy { it.season }.mapValues { it.value.size }
            val mSeasons = mEps.groupBy { it.season }.mapValues { it.value.size }
            val seasonDiff = (tSeasons.keys + mSeasons.keys).sorted().filter { tSeasons[it] != mSeasons[it] }.joinToString(" ") { "S$it:${tSeasons[it] ?: 0}/${mSeasons[it] ?: 0}" }
            log("SHOW $name [$outlet] tmdb=tv/$tid maze=$mid eps tmdb=${tEps.size} maze=${mEps.size} sameDate=$same off1=$d1 offMore=$dMore " +
                "stills tmdb=${tEps.count { it.still }} maze=${mEps.count { it.still }} next tmdb=${tNext?.let { "S${it.season}E${it.number} ${it.date}" }} maze=${mNext?.let { "S${it.season}E${it.number} ${it.date} t=${it.airtime} st=${it.stamp}" }}" +
                (if (seasonDiff.isNotEmpty()) " seasonCounts(tmdb/maze) $seasonDiff" else "") +
                (if (diffs.isNotEmpty()) " e.g. ${diffs.joinToString("; ")}" else ""))
        }
        log("TOTAL eps tmdb=$totT maze=$totM matched=$both sameDate=$dateSame off1=$dateDiff1 offMore=$dateDiffMore onlyTmdb=$onlyT onlyMaze=$onlyM stills tmdb=$stillT maze=$stillM webChannelEps=$webEps webNoAirtime=$webNoTime")

        // ---------- 2. Unreleased shows: TVmaze premieres in the next 60 days -> does TMDB know them?
        val premieres = linkedMapOf<Int, Triple<String, String, String?>>() // mazeId -> name, date, imdb
        for (d in 0 until 60 step 1) {
            val date = today.plusDays(d.toLong()).toString()
            val lists = listOfNotNull(maze("schedule?country=US&date=$date") as? JsonArray, maze("schedule/web?date=$date&country=US") as? JsonArray)
            lists.flatten().forEach { e ->
                val o = e.obj()
                if (o.i("season") == 1 && o.i("number") == 1) {
                    val sh = (o?.get("show") ?: o?.get("_embedded")?.obj()?.get("show")).obj() ?: return@forEach
                    val id = sh.i("id") ?: return@forEach
                    premieres.putIfAbsent(id, Triple(sh.s("name") ?: "?", o.s("airdate") ?: date, sh["externals"].obj().s("imdb")))
                }
            }
        }
        var tFound = 0; var tSameDate = 0
        for ((mid, p) in premieres) {
            val (name, date, imdb) = p
            val viaImdb = imdb?.let { tmdb("find/$it", token, "external_source" to "imdb_id").obj().arr("tv_results")?.firstOrNull().obj() }
            val hit = viaImdb ?: tmdb("search/tv", token, "query" to name, "first_air_date_year" to date.take(4)).obj().arr("results")?.firstOrNull().obj()
            val fad = hit.s("first_air_date")
            if (hit != null) tFound++
            if (fad == date) tSameDate++
            log("PREMIERE maze=$mid $name $date imdb=$imdb -> tmdb=${hit.i("id")} first_air_date=$fad")
        }
        log("PREMIERES (TVmaze, US, next 60 days): ${premieres.size}, on TMDB: $tFound, same date: $tSameDate")

        // ---------- 3. Reverse: TMDB Soon series -> does TVmaze know them?
        val tmdbSoon = Tmdb.networkIds.values.flatMap { nets ->
            (tmdb("discover/tv", token, "with_networks" to nets.joinToString("|"), "first_air_date.gte" to today.plusDays(1).toString(),
                "first_air_date.lte" to today.plusMonths(6).toString(), "sort_by" to "popularity.desc").obj().arr("results") ?: JsonArray(emptyList())).mapNotNull { it.obj() }
        }.distinctBy { it.i("id") }
        var mFound = 0; var mDated = 0
        for (o in tmdbSoon) {
            val id = o.i("id") ?: continue
            val name = o.s("name") ?: continue
            val imdb = tmdb("tv/$id/external_ids", token).obj().s("imdb_id")
            val m = imdb?.let { maze("lookup/shows?imdb=$it").obj() } ?: maze("singlesearch/shows?q=${java.net.URLEncoder.encode(name, "UTF-8")}").obj()
            val premiered = m.s("premiered")
            if (m != null) mFound++
            if (premiered != null) mDated++
            log("SOON tmdb=tv/$id $name first_air=${o.s("first_air_date")} imdb=$imdb -> maze=${m.i("id")} name=${m.s("name")} premiered=$premiered")
        }
        log("TMDB SOON series: ${tmdbSoon.size}, on TVmaze: $mFound, with a premiere date there: $mDated")

        // ---------- 4. Where-to-watch: what TMDB gives in place of deep links and app icons
        for (id in listOf("tv/66732", "tv/95396", "movie/603")) {
            val r = tmdb("$id/watch/providers", token).obj()?.get("results").obj()?.get("US").obj()
            log("PROVIDERS $id link=${r.s("link")} flatrate=" + (r.arr("flatrate")?.joinToString { val p = it.obj(); "${p.s("provider_name")} logo=${p.s("logo_path")}" } ?: "none"))
        }
        val logos = tmdb("watch/providers/tv", token, "watch_region" to "US").obj().arr("results")?.mapNotNull { it.obj() }
            ?.filter { (it.s("provider_name") ?: "").let { n -> listOf("Netflix", "Max", "HBO Max", "Disney Plus", "Apple TV", "Paramount Plus", "Peacock", "Amazon Prime Video", "YouTube TV", "Hulu").any { k -> n.equals(k, true) || n.startsWith("$k ", true) } } }
        logos?.forEach { log("LOGO ${it.s("provider_name")} https://image.tmdb.org/t/p/original${it.s("logo_path")}") }

        log("CALLS tmdb=$tmdbCalls tvmaze=$mazeCalls")
        java.io.File(System.getProperty("user.dir"), "build/api-compare.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
    }
}
