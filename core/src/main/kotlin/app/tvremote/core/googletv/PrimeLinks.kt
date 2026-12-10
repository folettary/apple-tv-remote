package app.tvremote.core.googletv

import java.net.URLDecoder

/**
 * Prime Video title links. The Prime Video app on Google TV and Fire TV only takes its own
 * app.primevideo.com/detail?gti= link; Amazon's other web links (watch.amazon.com,
 * amazon.com/gp/video, primevideo.com/detail) open in the TV's web browser instead.
 */
object PrimeLinks {
    private val GTI = Regex("amzn1\\.dv\\.gti\\.[0-9A-Za-z-]+")
    private val ASIN_PATH = Regex("/(?:gp/video/detail|gp/product|detail(?:/[^/?#]+)?|dp)/([0-9A-Z]{10,})(?:[/?#]|$)")
    private val ASIN_QUERY = Regex("[?&]asin=([0-9A-Za-z]+)")
    private val PAGE_TITLE = Regex("\"(?:pageTitleId|titleID|titleId)\"\\s*:\\s*\"(amzn1\\.dv\\.gti\\.[0-9A-Za-z-]+)\"")

    /** The link the Prime Video TV app opens a title from. */
    fun appLink(gti: String) = "https://app.primevideo.com/detail?gti=$gti"

    /** The title's Prime id (amzn1.dv.gti.…) when the link carries it, anywhere in it. */
    fun gti(url: String): String? = GTI.find(decode(url))?.value

    /** The title's Amazon id (ASIN) when the link carries one instead of a Prime id. */
    fun asin(url: String): String? {
        val u = decode(url)
        ASIN_QUERY.find(u)?.let { return it.groupValues[1] }
        return ASIN_PATH.find(u.substringBefore('?'))?.groupValues?.get(1)
    }

    /** Web pages that name the title's Prime id, for a link that only has its ASIN. */
    fun pagesFor(asin: String) = listOf(
        "https://www.primevideo.com/detail/$asin",
        "https://www.amazon.com/gp/video/detail/$asin",
    )

    /**
     * The title's own Prime id from its web page. The page names it as the page's title id;
     * failing that, the id it names far more often than any other (the others are suggestions).
     */
    fun gtiFromPage(html: String): String? {
        PAGE_TITLE.find(html)?.let { return it.groupValues[1] }
        val counts = GTI.findAll(html).groupingBy { it.value }.eachCount().entries.sortedByDescending { it.value }
        val top = counts.firstOrNull() ?: return null
        val next = counts.getOrNull(1)?.value ?: 0
        return top.key.takeIf { top.value >= 2 && top.value >= next * 2 }
    }

    private val EP_NUM = Regex("\"episodeNumber\"\\s*:\\s*\"?(\\d+)")
    private val SEASON_NUM = Regex("\"seasonNumber\"\\s*:\\s*\"?(\\d+)")
    private val OWN_ID = Regex("\"(?:titleI[dD]|catalogId|gti|id)\"\\s*:\\s*\"(amzn1\\.dv\\.gti\\.[0-9A-Za-z-]+)\"")
    private val KEY_ID = Regex("\"(amzn1\\.dv\\.gti\\.[0-9A-Za-z-]+)\"\\s*:\\s*$")

    /**
     * The Prime id of episode [episode] of season [season] on a show's web page. The page lists
     * each episode as a JSON object carrying its own id and its episode (and season) number; an
     * object without a season number counts only when the page has no other season's episodes.
     */
    fun episodeGti(page: String, season: Int, episode: Int): String? {
        val html = page.replace("&quot;", "\"")
        val hits = mutableListOf<Pair<String, Int?>>()
        for (m in EP_NUM.findAll(html)) {
            if (m.groupValues[1].toIntOrNull() != episode) continue
            val (start, end) = enclosingObject(html, m.range.first) ?: continue
            val obj = html.substring(start, end)
            val s = innerFirst(obj, SEASON_NUM)?.toIntOrNull()
            if (s != null && s != season) continue
            val id = innerFirst(obj, OWN_ID)
                ?: KEY_ID.find(html.substring(maxOf(0, start - 120), start))?.groupValues?.get(1)
                ?: continue
            hits += id to s
        }
        return (hits.firstOrNull { it.second == season } ?: hits.firstOrNull())?.first
    }

    /** The Prime id of season [season]'s own page, when a show's page links its other seasons. */
    fun seasonGti(page: String, season: Int): String? {
        val html = page.replace("&quot;", "\"")
        for (m in SEASON_NUM.findAll(html)) {
            if (m.groupValues[1].toIntOrNull() != season) continue
            val (start, end) = enclosingObject(html, m.range.first) ?: continue
            val obj = html.substring(start, end)
            if (EP_NUM.containsMatchIn(obj)) continue
            (innerFirst(obj, OWN_ID) ?: KEY_ID.find(html.substring(maxOf(0, start - 120), start))?.groupValues?.get(1))?.let { return it }
        }
        return null
    }

    /** A match at the object's own level (not inside a nested object). */
    private fun innerFirst(obj: String, re: Regex): String? =
        re.findAll(obj).firstOrNull { depthAt(obj, it.range.first) == 1 }?.groupValues?.get(1)

    private fun depthAt(s: String, pos: Int): Int {
        var d = 0; var inStr = false; var i = 0
        while (i < pos) {
            val c = s[i]
            if (inStr) { if (c == '\\') i++ else if (c == '"') inStr = false }
            else when (c) { '"' -> inStr = true; '{' -> d++; '}' -> d-- }
            i++
        }
        return d
    }

    /** The bounds of the innermost JSON object around [pos] (start at '{', end after '}'). */
    private fun enclosingObject(s: String, pos: Int, reach: Int = 6000): Pair<Int, Int>? {
        var d = 0; var i = pos
        val low = maxOf(0, pos - reach)
        var start = -1
        while (i > low) {
            i--
            when (s[i]) { '}' -> d++; '{' -> if (d == 0) { start = i; break } else d-- }
        }
        if (start < 0) return null
        d = 0; i = start
        val high = minOf(s.length, pos + reach)
        var inStr = false
        while (i < high) {
            val c = s[i]
            if (inStr) { if (c == '\\') i++ else if (c == '"') inStr = false }
            else when (c) { '"' -> inStr = true; '{' -> d++; '}' -> { d--; if (d == 0) return start to i + 1 } }
            i++
        }
        return null
    }

    private fun decode(url: String) = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
}
