import AdShieldCore
import Foundation

/// User settings and counters, stored in the App Group shared with the tunnel.
@MainActor
final class AppModel: ObservableObject {
    private let defaults = SharedConfig.defaults

    @Published var allowlist: [String] { didSet { defaults.set(allowlist, forKey: SharedConfig.Key.allowlist) } }
    @Published var customBlocked: [String] { didSet { defaults.set(customBlocked, forKey: SharedConfig.Key.customBlocked) } }
    @Published var useExtendedLists: Bool { didSet { defaults.set(useExtendedLists, forKey: SharedConfig.Key.useExtendedLists) } }
    @Published var upstreamDNS: String { didSet { defaults.set(upstreamDNS, forKey: SharedConfig.Key.upstreamDNS) } }

    @Published private(set) var sessionBlocked = 0
    @Published private(set) var lifetimeBlocked = 0
    @Published private(set) var ruleCount = 0
    @Published private(set) var listsUpdatedAt: Date?
    @Published private(set) var downloading = false

    init() {
        allowlist = defaults.stringArray(forKey: SharedConfig.Key.allowlist) ?? []
        customBlocked = defaults.stringArray(forKey: SharedConfig.Key.customBlocked) ?? []
        useExtendedLists = defaults.bool(forKey: SharedConfig.Key.useExtendedLists)
        upstreamDNS = defaults.string(forKey: SharedConfig.Key.upstreamDNS) ?? SharedConfig.defaultUpstream
        refreshStats()
        Task { await countRules() }
    }

    func refreshStats() {
        sessionBlocked = defaults.integer(forKey: SharedConfig.Key.sessionBlocked)
        lifetimeBlocked = defaults.integer(forKey: SharedConfig.Key.lifetimeBlocked)
        let t = defaults.double(forKey: SharedConfig.Key.listsUpdatedAt)
        listsUpdatedAt = t > 0 ? Date(timeIntervalSince1970: t) : nil
    }

    /// Counts the active rules (the tunnel does the same load when it starts).
    func countRules() async {
        let url = Bundle.main.url(forResource: "blocklist", withExtension: "txt")
        let count = await Task.detached(priority: .utility) {
            SharedConfig.loadMatcher(bundledList: url).count
        }.value
        ruleCount = count
    }

    func allow(_ domain: String) {
        guard let d = DomainMatcher.normalize(domain) else { return }
        customBlocked.removeAll { $0 == d }
        if !allowlist.contains(d) { allowlist.append(d) }
    }

    func block(_ domain: String) {
        guard let d = HostsParser.parseLine(domain) else { return }
        allowlist.removeAll { $0 == d }
        if !customBlocked.contains(d) { customBlocked.append(d) }
    }

    var downloadedListCount: Int {
        let files = try? FileManager.default.contentsOfDirectory(at: SharedConfig.listsDirectory, includingPropertiesForKeys: nil)
        return files?.filter { $0.pathExtension == "txt" }.count ?? 0
    }

    /// Downloads the community lists into the App Group. Returns how many succeeded.
    func downloadExtendedLists() async -> Int {
        downloading = true
        defer { downloading = false }
        var ok = 0
        for list in SharedConfig.extendedLists {
            guard let url = URL(string: list.url) else { continue }
            do {
                let (data, response) = try await URLSession.shared.data(from: url)
                guard (response as? HTTPURLResponse)?.statusCode == 200,
                      let text = String(data: data, encoding: .utf8) else { continue }
                var parsed = Set<String>()
                HostsParser.parse(text, into: &parsed)
                guard parsed.count > 100 else { continue }
                // Store the cleaned-up domain list: smaller and faster for the tunnel to load.
                let cleaned = parsed.sorted().joined(separator: "\n")
                try cleaned.write(to: SharedConfig.listsDirectory.appendingPathComponent(list.file), atomically: true, encoding: .utf8)
                ok += 1
            } catch {
                continue
            }
        }
        if ok > 0 {
            defaults.set(Date().timeIntervalSince1970, forKey: SharedConfig.Key.listsUpdatedAt)
        }
        refreshStats()
        return ok
    }
}
