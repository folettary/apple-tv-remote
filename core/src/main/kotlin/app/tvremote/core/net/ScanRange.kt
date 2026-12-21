package app.tvremote.core.net

/**
 * The other addresses on a phone's network, for finding a device by an open port. Mesh routers
 * often use a network wider than the usual 254 addresses (TP-Link Deco: 192.168.68.1 to
 * 192.168.71.254), and a device there can be handed any of them, so the whole network counts.
 */
object ScanRange {
    /** The widest network scanned (/22, about 1000 addresses); in a wider one, the /22 around the phone. */
    private const val WIDEST = 22

    /** Every address in [ip]'s network but its own, the phone's own block of 256 first. */
    fun hosts(ip: String, prefixLength: Int): List<String> {
        // A narrower network is still scanned as a /24, as always: the extra addresses just don't answer.
        val prefix = prefixLength.coerceIn(WIDEST, 24)
        val mine = toInt(ip) ?: return emptyList()
        val base = mine and (-1 shl (32 - prefix))
        val myBlock = mine ushr 8
        return (1 until (1 shl (32 - prefix)) - 1).map { base + it }
            .filter { it != mine }
            .sortedBy { if (it ushr 8 == myBlock) 0 else 1 }
            .map(::toText)
    }

    private fun toInt(ip: String): Int? {
        val p = ip.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        return if (p.size == 4) p.fold(0) { a, n -> (a shl 8) or n } else null
    }

    private fun toText(n: Int) = "${n ushr 24}.${(n shr 16) and 255}.${(n shr 8) and 255}.${n and 255}"
}
