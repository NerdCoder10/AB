package com.adshield.app.filter

/**
 * Parses blocklists in either hosts-file format ("0.0.0.0 ads.example.com")
 * or plain domain-per-line format ("ads.example.com"). Also tolerates the
 * common Adblock-style "||domain^" syntax used by DNS blocklists.
 */
object HostsParser {
    private val SINK_ADDRESSES = setOf("0.0.0.0", "127.0.0.1", "::", "::1", "0", "::0")
    private val IGNORED_HOSTS = setOf("localhost", "localhost.localdomain", "local", "broadcasthost", "ip6-localhost", "ip6-loopback", "0.0.0.0")
    private val DOMAIN_REGEX = Regex("^[a-z0-9_]([a-z0-9_-]{0,62}\\.)+[a-z0-9-]{1,63}$")

    fun parseLine(raw: String): String? {
        var line = raw.substringBefore('#').trim()
        if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return null
        if (line.startsWith("||")) {
            line = line.removePrefix("||").substringBefore('^').substringBefore('$')
        } else {
            val parts = line.split(Regex("\\s+"))
            line = when {
                parts.size >= 2 && parts[0] in SINK_ADDRESSES -> parts[1]
                parts.size == 1 -> parts[0]
                else -> return null
            }
        }
        val domain = line.trimEnd('.').lowercase()
        if (domain in IGNORED_HOSTS || !DOMAIN_REGEX.matches(domain)) return null
        return domain
    }

    fun parse(lines: Sequence<String>, into: MutableSet<String> = HashSet()): MutableSet<String> {
        for (l in lines) parseLine(l)?.let { into.add(it) }
        return into
    }
}
