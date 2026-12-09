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

    private fun decode(url: String) = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
}
