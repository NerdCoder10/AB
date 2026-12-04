import XCTest
@testable import AdShieldCore

final class DNSPacketTests: XCTestCase {
    /// Builds an IPv4/UDP DNS query packet like the ones an app sends into the tunnel.
    func queryPacket(_ name: String, qtype: UInt16 = 1, id: UInt16 = 0x1234, proto: UInt8 = 17) -> [UInt8] {
        var qname: [UInt8] = []
        for label in name.split(separator: ".") {
            qname.append(UInt8(label.utf8.count))
            qname.append(contentsOf: label.utf8)
        }
        qname.append(0)
        var dns = [UInt8](repeating: 0, count: 12 + qname.count + 4)
        DNSPacket.put16(&dns, 0, id)
        DNSPacket.put16(&dns, 2, 0x0100)
        DNSPacket.put16(&dns, 4, 1)
        dns.replaceSubrange(12..<(12 + qname.count), with: qname)
        DNSPacket.put16(&dns, 12 + qname.count, qtype)
        DNSPacket.put16(&dns, 14 + qname.count, 1)

        var p = [UInt8](repeating: 0, count: 28 + dns.count)
        p[0] = 0x45
        DNSPacket.put16(&p, 2, UInt16(p.count))
        p[8] = 64
        p[9] = proto
        p.replaceSubrange(12..<16, with: [10, 111, 222, 2])
        p.replaceSubrange(16..<20, with: [10, 111, 222, 1])
        DNSPacket.put16(&p, 10, DNSPacket.ipChecksum(p, offset: 0, length: 20))
        DNSPacket.put16(&p, 20, 40000)
        DNSPacket.put16(&p, 22, 53)
        DNSPacket.put16(&p, 24, UInt16(8 + dns.count))
        p.replaceSubrange(28..<p.count, with: dns)
        return p
    }

    func testParsesQueryNameTypeAndPorts() throws {
        let q = try XCTUnwrap(DNSPacket.parseQuery(queryPacket("Ads.Example.COM", qtype: 28)))
        XCTAssertEqual(q.name, "ads.example.com")
        XCTAssertEqual(q.qtype, 28)
        XCTAssertEqual(q.srcPort, 40000)
        XCTAssertEqual(q.dstPort, 53)
    }

    func testIgnoresNonUDPAndGarbage() {
        XCTAssertNil(DNSPacket.parseQuery(queryPacket("a.com", proto: 6)))
        XCTAssertNil(DNSPacket.parseQuery([UInt8](repeating: 0, count: 10)))
        var v6 = [UInt8](repeating: 0, count: 60); v6[0] = 0x60
        XCTAssertNil(DNSPacket.parseQuery(v6))
    }

    func testIgnoresResponses() {
        var p = queryPacket("a.com")
        p[30] |= 0x80
        XCTAssertNil(DNSPacket.parseQuery(p))
    }

    func testBlockedResponseIsNXDomainWithSameIDAndQuestion() throws {
        let q = try XCTUnwrap(DNSPacket.parseQuery(queryPacket("ads.example.com", id: 0xBEEF)))
        let r = DNSPacket.blockedResponse(for: q)
        XCTAssertEqual(DNSPacket.u16(r, 0), 0xBEEF)
        let flags = DNSPacket.u16(r, 2)
        XCTAssertEqual(flags & 0x8000, 0x8000)
        XCTAssertEqual(flags & 0x0100, 0x0100)
        XCTAssertEqual(flags & 0xF, DNSPacket.rcodeNXDomain)
        XCTAssertEqual(DNSPacket.u16(r, 4), 1)
        XCTAssertEqual(DNSPacket.u16(r, 6), 0)
        XCTAssertEqual(DNSPacket.readName(r, start: 12)?.0, "ads.example.com")
    }

    func testResponsePacketSwapsAddressesAndPortsWithValidChecksum() throws {
        let q = try XCTUnwrap(DNSPacket.parseQuery(queryPacket("x.com")))
        let payload: [UInt8] = [1, 2, 3, 4, 5]
        let p = DNSPacket.responsePacket(for: q, payload: payload)
        XCTAssertEqual(p.count, 28 + payload.count)
        XCTAssertEqual(Int(DNSPacket.u16(p, 2)), p.count)
        XCTAssertEqual(Array(p[12..<16]), q.dstIP)
        XCTAssertEqual(Array(p[16..<20]), q.srcIP)
        XCTAssertEqual(DNSPacket.u16(p, 20), 53)
        XCTAssertEqual(DNSPacket.u16(p, 22), 40000)
        XCTAssertEqual(DNSPacket.ipChecksum(p, offset: 0, length: 20), 0)
        XCTAssertEqual(Array(p[28...]), payload)
    }
}

final class DomainMatcherTests: XCTestCase {
    let matcher = DomainMatcher(
        blocked: ["applovin.com", "unityads.unity3d.com", "doubleclick.net"],
        allowed: ["safe.doubleclick.net"]
    )

    func testBlocksExactAndSubdomains() {
        XCTAssertTrue(matcher.isBlocked("applovin.com"))
        XCTAssertTrue(matcher.isBlocked("ms.applovin.com"))
        XCTAssertTrue(matcher.isBlocked("auction.unityads.unity3d.com"))
        XCTAssertTrue(matcher.isBlocked("GoogleAds.G.DoubleClick.net."))
    }

    func testDoesNotBlockLookalikesOrParents() {
        XCTAssertFalse(matcher.isBlocked("notapplovin.com"))
        XCTAssertFalse(matcher.isBlocked("unity3d.com"))
        XCTAssertFalse(matcher.isBlocked("cdn.unity3d.com"))
        XCTAssertFalse(matcher.isBlocked("com"))
        XCTAssertFalse(matcher.isBlocked(""))
    }

    func testAllowlistWins() {
        XCTAssertFalse(matcher.isBlocked("safe.doubleclick.net"))
        XCTAssertFalse(matcher.isBlocked("x.safe.doubleclick.net"))
        XCTAssertTrue(matcher.isBlocked("other.doubleclick.net"))
    }

    func testParsesHostsAndPlainFormats() {
        XCTAssertEqual(HostsParser.parseLine("0.0.0.0 ads.example.com"), "ads.example.com")
        XCTAssertEqual(HostsParser.parseLine("127.0.0.1\tAds.Example.com  # comment"), "ads.example.com")
        XCTAssertEqual(HostsParser.parseLine("ads.example.com"), "ads.example.com")
        XCTAssertEqual(HostsParser.parseLine("||ads.example.com^"), "ads.example.com")
        XCTAssertNil(HostsParser.parseLine("# comment"))
        XCTAssertNil(HostsParser.parseLine("127.0.0.1 localhost"))
        XCTAssertNil(HostsParser.parseLine("0.0.0.0 0.0.0.0"))
        XCTAssertNil(HostsParser.parseLine("192.168.1.1 router.lan"))
        XCTAssertNil(HostsParser.parseLine("not a domain"))
    }

    /// The iOS app bundles the same list as the Android app.
    func testSharedBlocklistCoversMajorAdNetworks() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../../app/src/main/assets/blocklist.txt").standardized
        var rules = Set<String>()
        HostsParser.parse(try String(contentsOf: url, encoding: .utf8), into: &rules)
        let m = DomainMatcher(blocked: rules)
        for d in ["googleads.g.doubleclick.net", "auction.unityads.unity3d.com", "ms.applovin.com",
                  "outcome-ssp.supersonicads.com", "ads.api.vungle.com", "live.chartboost.com",
                  "api16-access-sg.pangle.io", "imasdk.googleapis.com", "mssl.fwmrm.net"] {
            XCTAssertTrue(m.isBlocked(d), d)
        }
        for d in ["www.google.com", "www.youtube.com", "googlevideo.com", "graph.facebook.com",
                  "play.googleapis.com", "api.spotify.com", "netflix.com", "unity3d.com", "apple.com"] {
            XCTAssertFalse(m.isBlocked(d), d)
        }
    }
}
