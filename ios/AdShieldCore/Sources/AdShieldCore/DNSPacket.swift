import Foundation

/// A DNS query captured from the tunnel, as an IPv4/UDP packet.
public struct DNSQuery: Equatable {
    public let srcIP: [UInt8]
    public let dstIP: [UInt8]
    public let srcPort: UInt16
    public let dstPort: UInt16
    /// Raw DNS message (the UDP payload).
    public let dns: [UInt8]
    /// Lower-case query name without a trailing dot, e.g. "ads.example.com".
    public let name: String
    public let qtype: UInt16
    /// Offset in `dns` just past the first question (header + qname + qtype + qclass).
    public let questionEnd: Int
}

/// Minimal parsing and building of IPv4/UDP/DNS packets. Same logic as the Android app.
public enum DNSPacket {
    static let ipv4Header = 20
    static let udpHeader = 8
    static let dnsHeader = 12
    static let protoUDP: UInt8 = 17
    public static let rcodeNXDomain: UInt16 = 3

    /// Parses an IPv4 UDP packet carrying a standard DNS query. Returns nil for anything else.
    public static func parseQuery(_ packet: [UInt8]) -> DNSQuery? {
        let length = packet.count
        guard length >= ipv4Header + udpHeader + dnsHeader else { return nil }
        guard packet[0] >> 4 == 4 else { return nil }
        let ihl = Int(packet[0] & 0x0F) * 4
        guard ihl >= ipv4Header, length >= ihl + udpHeader + dnsHeader else { return nil }
        guard packet[9] == protoUDP else { return nil }
        let frag = u16(packet, 6)
        guard frag & 0x1FFF == 0, frag & 0x2000 == 0 else { return nil } // ignore fragments

        let totalLen = min(Int(u16(packet, 2)), length)
        let udpLen = Int(u16(packet, ihl + 4))
        let payloadStart = ihl + udpHeader
        let payloadEnd = min(ihl + udpLen, totalLen)
        guard payloadEnd - payloadStart >= dnsHeader else { return nil }

        let dns = Array(packet[payloadStart..<payloadEnd])
        let flags = u16(dns, 2)
        guard flags & 0x8000 == 0 else { return nil }        // a response, not a query
        guard (flags >> 11) & 0xF == 0 else { return nil }   // standard QUERY only
        guard u16(dns, 4) >= 1 else { return nil }

        guard let (name, nameEnd) = readName(dns, start: dnsHeader), nameEnd + 4 <= dns.count else { return nil }
        return DNSQuery(
            srcIP: Array(packet[12..<16]),
            dstIP: Array(packet[16..<20]),
            srcPort: u16(packet, ihl),
            dstPort: u16(packet, ihl + 2),
            dns: dns,
            name: name,
            qtype: u16(dns, nameEnd),
            questionEnd: nameEnd + 4
        )
    }

    /// Reads an uncompressed QNAME. Returns the dotted lower-case name and the offset after it.
    public static func readName(_ dns: [UInt8], start: Int) -> (String, Int)? {
        var labels: [String] = []
        var total = 0
        var pos = start
        while true {
            guard pos < dns.count else { return nil }
            let len = Int(dns[pos])
            pos += 1
            if len == 0 { break }
            guard len & 0xC0 == 0 else { return nil } // no compression pointers in a query
            guard pos + len <= dns.count, total + len <= 253 else { return nil }
            let bytes = dns[pos..<(pos + len)].map { b -> UInt8 in
                (b >= 65 && b <= 90) ? b + 32 : b // ASCII lower-case
            }
            labels.append(String(decoding: bytes, as: UTF8.self))
            total += len + 1
            pos += len
        }
        return (labels.joined(separator: "."), pos)
    }

    /// Builds an NXDOMAIN ("no such domain") answer echoing the question.
    public static func blockedResponse(for query: DNSQuery) -> [UInt8] {
        var resp = Array(query.dns[0..<query.questionEnd])
        let rd = u16(query.dns, 2) & 0x0100
        put16(&resp, 2, 0x8000 | rd | 0x0080 | rcodeNXDomain) // QR | RD | RA | NXDOMAIN
        put16(&resp, 4, 1)
        put16(&resp, 6, 0)
        put16(&resp, 8, 0)
        put16(&resp, 10, 0)
        return resp
    }

    /// Wraps a DNS payload in an IPv4/UDP packet addressed back to the original sender.
    public static func responsePacket(for query: DNSQuery, payload: [UInt8]) -> [UInt8] {
        let total = ipv4Header + udpHeader + payload.count
        var p = [UInt8](repeating: 0, count: total)
        p[0] = 0x45
        put16(&p, 2, UInt16(total))
        put16(&p, 6, 0x4000) // don't fragment
        p[8] = 64
        p[9] = protoUDP
        p.replaceSubrange(12..<16, with: query.dstIP) // swap addresses
        p.replaceSubrange(16..<20, with: query.srcIP)
        put16(&p, 10, ipChecksum(p, offset: 0, length: ipv4Header))

        put16(&p, ipv4Header, query.dstPort) // swap ports
        put16(&p, ipv4Header + 2, query.srcPort)
        put16(&p, ipv4Header + 4, UInt16(udpHeader + payload.count))
        // UDP checksum 0 means "not computed", which IPv4 allows.
        p.replaceSubrange((ipv4Header + udpHeader)..<total, with: payload)
        return p
    }

    public static func ipChecksum(_ buf: [UInt8], offset: Int, length: Int) -> UInt16 {
        var sum: UInt32 = 0
        var i = offset
        while i < offset + length - 1 {
            sum += UInt32(u16(buf, i))
            i += 2
        }
        if length % 2 == 1 { sum += UInt32(buf[offset + length - 1]) << 8 }
        while sum >> 16 != 0 { sum = (sum & 0xFFFF) + (sum >> 16) }
        return ~UInt16(sum)
    }

    public static func u16(_ b: [UInt8], _ off: Int) -> UInt16 {
        (UInt16(b[off]) << 8) | UInt16(b[off + 1])
    }

    public static func put16(_ b: inout [UInt8], _ off: Int, _ v: UInt16) {
        b[off] = UInt8(v >> 8)
        b[off + 1] = UInt8(v & 0xFF)
    }
}
