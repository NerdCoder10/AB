import Foundation

/// Parses blocklists in hosts-file format ("0.0.0.0 ads.example.com"), plain
/// domain-per-line format, or Adblock-style "||domain^" lines.
public enum HostsParser {
    static let sinkAddresses: Set<String> = ["0.0.0.0", "127.0.0.1", "::", "::1", "0", "::0"]
    static let ignoredHosts: Set<String> = [
        "localhost", "localhost.localdomain", "local", "broadcasthost", "ip6-localhost", "ip6-loopback", "0.0.0.0",
    ]

    public static func parseLine(_ raw: Substring) -> String? {
        var line = raw.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first ?? ""
        line = Substring(line.trimmingCharacters(in: .whitespaces))
        guard !line.isEmpty, !line.hasPrefix("!"), !line.hasPrefix("[") else { return nil }
        if line.hasPrefix("||") {
            line = line.dropFirst(2)
            if let i = line.firstIndex(where: { $0 == "^" || $0 == "$" }) { line = line[..<i] }
        } else {
            let parts = line.split(whereSeparator: { $0 == " " || $0 == "\t" })
            if parts.count >= 2, sinkAddresses.contains(String(parts[0])) {
                line = parts[1]
            } else if parts.count == 1 {
                line = parts[0]
            } else {
                return nil
            }
        }
        var domain = line.lowercased()
        while domain.hasSuffix(".") { domain.removeLast() }
        guard !ignoredHosts.contains(domain), isValidDomain(domain) else { return nil }
        return domain
    }

    public static func parseLine(_ raw: String) -> String? { parseLine(Substring(raw)) }

    public static func parse(_ text: String, into set: inout Set<String>) {
        text.split(whereSeparator: \.isNewline).forEach { line in
            if let d = parseLine(line) { set.insert(d) }
        }
    }

    /// Letters, digits, '-', '_' in dot-separated labels; at least two labels; not an IP.
    static func isValidDomain(_ d: String) -> Bool {
        guard d.count <= 253 else { return false }
        let labels = d.split(separator: ".", omittingEmptySubsequences: false)
        guard labels.count >= 2 else { return false }
        for label in labels {
            guard !label.isEmpty, label.count <= 63 else { return false }
            for c in label.utf8 {
                let ok = (c >= 97 && c <= 122) || (c >= 48 && c <= 57) || c == 45 || c == 95
                if !ok { return false }
            }
        }
        // The last label (TLD) must not be all digits, which rules out IP addresses.
        return !labels.last!.allSatisfy(\.isNumber)
    }
}
