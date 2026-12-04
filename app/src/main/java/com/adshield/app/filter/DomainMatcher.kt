package com.adshield.app.filter

/**
 * Decides whether a domain is blocked. A rule for "example.com" also covers every
 * subdomain such as "ads.example.com". Allow rules always win over block rules.
 */
class DomainMatcher(
    private val blocked: Set<String>,
    private val allowed: Set<String> = emptySet(),
) {
    val size: Int get() = blocked.size

    fun isBlocked(domain: String): Boolean {
        val d = normalize(domain) ?: return false
        if (matches(d, allowed)) return false
        return matches(d, blocked)
    }

    private fun matches(domain: String, rules: Set<String>): Boolean {
        if (rules.isEmpty()) return false
        var d = domain
        while (true) {
            if (d in rules) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }

    companion object {
        fun normalize(domain: String): String? {
            val d = domain.trim().trimEnd('.').lowercase()
            return d.ifEmpty { null }
        }
    }
}
