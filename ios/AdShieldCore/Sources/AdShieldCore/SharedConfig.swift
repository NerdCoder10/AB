import Foundation

/// Settings and stats shared between the app and the packet tunnel extension
/// through an App Group. Change `appGroup` if you change the bundle identifier.
public enum SharedConfig {
    public static let appGroup = "group.com.adshield.app"
    public static let tunnelAddress = "10.111.222.2"
    public static let virtualDNS = "10.111.222.1"
    public static let defaultUpstream = "1.1.1.1"

    public struct DNSChoice: Hashable {
        public let address: String
        public let label: String
    }

    public static let dnsChoices: [DNSChoice] = [
        DNSChoice(address: "1.1.1.1", label: "Cloudflare (1.1.1.1)"),
        DNSChoice(address: "8.8.8.8", label: "Google (8.8.8.8)"),
        DNSChoice(address: "9.9.9.9", label: "Quad9 (9.9.9.9)"),
        DNSChoice(address: "94.140.14.14", label: "AdGuard DNS (extra ad blocking)"),
    ]

    public static let extendedLists: [(file: String, url: String)] = [
        ("stevenblack.txt", "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"),
        ("adaway.txt", "https://adaway.org/hosts.txt"),
    ]

    public enum Key {
        public static let allowlist = "allowlist"
        public static let customBlocked = "customBlocked"
        public static let useExtendedLists = "useExtendedLists"
        public static let upstreamDNS = "upstreamDNS"
        public static let lifetimeBlocked = "lifetimeBlocked"
        public static let sessionBlocked = "sessionBlocked"
        public static let sessionQueries = "sessionQueries"
        public static let ruleCount = "ruleCount"
        public static let listsUpdatedAt = "listsUpdatedAt"
    }

    /// Messages the app sends to the running tunnel.
    public enum Message: UInt8 {
        case reloadRules = 1
        case fetchLog = 2
    }

    public static var defaults: UserDefaults {
        UserDefaults(suiteName: appGroup) ?? .standard
    }

    public static var containerURL: URL {
        #if canImport(Darwin)
        if let url = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup) {
            return url
        }
        #endif
        return FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
    }

    public static var listsDirectory: URL {
        let url = containerURL.appendingPathComponent("lists", isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    /// Builds the matcher from the bundled list, downloaded lists (if enabled) and user rules.
    public static func loadMatcher(bundledList: URL?) -> DomainMatcher {
        let d = defaults
        var blocked = Set<String>()
        blocked.reserveCapacity(4096)
        if let url = bundledList, let text = try? String(contentsOf: url, encoding: .utf8) {
            HostsParser.parse(text, into: &blocked)
        }
        if d.bool(forKey: Key.useExtendedLists) {
            let files = (try? FileManager.default.contentsOfDirectory(at: listsDirectory, includingPropertiesForKeys: nil)) ?? []
            for f in files where f.pathExtension == "txt" {
                if let text = try? String(contentsOf: f, encoding: .utf8) { HostsParser.parse(text, into: &blocked) }
            }
        }
        for rule in d.stringArray(forKey: Key.customBlocked) ?? [] {
            if let n = DomainMatcher.normalize(rule) { blocked.insert(n) }
        }
        let allowed = Set((d.stringArray(forKey: Key.allowlist) ?? []).compactMap(DomainMatcher.normalize))
        return DomainMatcher(blocked: blocked, allowed: allowed)
    }
}

/// One line of the activity log.
public struct LogEntry: Codable, Hashable, Identifiable {
    public let id: UUID
    public let time: Date
    public let domain: String
    public let blocked: Bool

    public init(time: Date = Date(), domain: String, blocked: Bool) {
        self.id = UUID()
        self.time = time
        self.domain = domain
        self.blocked = blocked
    }
}
