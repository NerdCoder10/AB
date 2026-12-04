import Foundation

/// Decides whether a domain is blocked. A rule for "example.com" also covers every
/// subdomain such as "ads.example.com". Allow rules always win over block rules.
public struct DomainMatcher {
    private let blocked: Set<String>
    private let allowed: Set<String>

    public init(blocked: Set<String>, allowed: Set<String> = []) {
        self.blocked = blocked
        self.allowed = allowed
    }

    public var count: Int { blocked.count }

    public func isBlocked(_ domain: String) -> Bool {
        guard let d = DomainMatcher.normalize(domain) else { return false }
        if matches(d, allowed) { return false }
        return matches(d, blocked)
    }

    private func matches(_ domain: String, _ rules: Set<String>) -> Bool {
        if rules.isEmpty { return false }
        var d = Substring(domain)
        while true {
            if rules.contains(String(d)) { return true }
            guard let dot = d.firstIndex(of: ".") else { return false }
            d = d[d.index(after: dot)...]
        }
    }

    public static func normalize(_ domain: String) -> String? {
        var d = domain.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        while d.hasSuffix(".") { d.removeLast() }
        return d.isEmpty ? nil : d
    }
}
