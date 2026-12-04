import AdShieldCore
import Foundation
import Network
import NetworkExtension

/// The on-device "VPN". It only captures DNS: every lookup goes to a virtual DNS server
/// inside the tunnel. Ad and tracking domains get NXDOMAIN, everything else is forwarded
/// to a normal DNS server. No other traffic enters the tunnel.
final class PacketTunnelProvider: NEPacketTunnelProvider {
    private let queue = DispatchQueue(label: "com.adshield.tunnel")
    private let forwardQueue = DispatchQueue(label: "com.adshield.forward", attributes: .concurrent)

    // All state below is only touched on `queue`.
    private var matcher = DomainMatcher(blocked: [])
    private var upstream = NWEndpoint.Host(SharedConfig.defaultUpstream)
    private var log: [LogEntry] = []
    private var sessionBlocked = 0
    private var sessionQueries = 0
    private var lifetimeBase = 0
    private var statsDirty = false
    private var running = false
    private var statsTimer: DispatchSourceTimer?

    private static let maxLog = 300

    override func startTunnel(options: [String: NSObject]?, completionHandler: @escaping (Error?) -> Void) {
        queue.sync {
            reloadRules()
            lifetimeBase = SharedConfig.defaults.integer(forKey: SharedConfig.Key.lifetimeBlocked)
            sessionBlocked = 0
            sessionQueries = 0
            statsDirty = true
            flushStats()
        }

        let settings = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: "127.0.0.1")
        let ipv4 = NEIPv4Settings(addresses: [SharedConfig.tunnelAddress], subnetMasks: ["255.255.255.255"])
        // Only traffic to the virtual DNS server is routed into the tunnel.
        ipv4.includedRoutes = [NEIPv4Route(destinationAddress: SharedConfig.virtualDNS, subnetMask: "255.255.255.255")]
        settings.ipv4Settings = ipv4
        let dns = NEDNSSettings(servers: [SharedConfig.virtualDNS])
        dns.matchDomains = [""] // use our DNS server for every domain
        settings.dnsSettings = dns
        settings.mtu = 1500

        setTunnelNetworkSettings(settings) { [weak self] error in
            guard let self else { return }
            if let error {
                completionHandler(error)
                return
            }
            self.queue.async {
                self.running = true
                self.startStatsTimer()
            }
            completionHandler(nil)
            self.readPackets()
        }
    }

    override func stopTunnel(with reason: NEProviderStopReason, completionHandler: @escaping () -> Void) {
        queue.sync {
            running = false
            statsTimer?.cancel()
            statsTimer = nil
            statsDirty = true
            flushStats()
        }
        completionHandler()
    }

    override func handleAppMessage(_ messageData: Data, completionHandler: ((Data?) -> Void)?) {
        guard let byte = messageData.first, let message = SharedConfig.Message(rawValue: byte) else {
            completionHandler?(nil)
            return
        }
        queue.async {
            switch message {
            case .reloadRules:
                self.reloadRules()
                completionHandler?(nil)
            case .fetchLog:
                completionHandler?(try? JSONEncoder().encode(self.log))
            }
        }
    }

    // MARK: - Packet loop

    private func readPackets() {
        packetFlow.readPackets { [weak self] packets, protocols in
            guard let self else { return }
            self.queue.async {
                guard self.running else { return }
                for (packet, proto) in zip(packets, protocols) where proto.int32Value == AF_INET {
                    if let query = DNSPacket.parseQuery([UInt8](packet)) {
                        self.handle(query)
                    }
                }
            }
            self.readPackets()
        }
    }

    /// Called on `queue`.
    private func handle(_ query: DNSQuery) {
        let blocked = matcher.isBlocked(query.name)
        sessionQueries += 1
        if blocked { sessionBlocked += 1 }
        statsDirty = true
        log.insert(LogEntry(domain: query.name, blocked: blocked), at: 0)
        if log.count > Self.maxLog { log.removeLast(log.count - Self.maxLog) }

        if blocked {
            write(DNSPacket.responsePacket(for: query, payload: DNSPacket.blockedResponse(for: query)))
        } else {
            forward(query, to: upstream)
        }
    }

    private func forward(_ query: DNSQuery, to host: NWEndpoint.Host) {
        let connection = NWConnection(host: host, port: 53, using: .udp)
        connection.stateUpdateHandler = { state in
            if case .failed = state { connection.cancel() }
        }
        connection.start(queue: forwardQueue)
        connection.send(content: Data(query.dns), completion: .contentProcessed { error in
            if error != nil { connection.cancel() }
        })
        connection.receiveMessage { [weak self] data, _, _, error in
            defer { connection.cancel() }
            guard let self, let data, error == nil else { return }
            self.write(DNSPacket.responsePacket(for: query, payload: [UInt8](data)))
        }
        // Give up after 5 seconds; the system resolver will retry.
        forwardQueue.asyncAfter(deadline: .now() + 5) { connection.cancel() }
    }

    private func write(_ packet: [UInt8]) {
        packetFlow.writePackets([Data(packet)], withProtocols: [NSNumber(value: AF_INET)])
    }

    // MARK: - Rules and stats

    /// Called on `queue`.
    private func reloadRules() {
        let bundled = Bundle.main.url(forResource: "blocklist", withExtension: "txt")
        matcher = SharedConfig.loadMatcher(bundledList: bundled)
        let dns = SharedConfig.defaults.string(forKey: SharedConfig.Key.upstreamDNS) ?? SharedConfig.defaultUpstream
        upstream = NWEndpoint.Host(dns)
    }

    private func startStatsTimer() {
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 1, repeating: 1)
        timer.setEventHandler { [weak self] in self?.flushStats() }
        timer.resume()
        statsTimer = timer
    }

    /// Writes counters to the shared App Group so the app can show them. Called on `queue`.
    private func flushStats() {
        guard statsDirty else { return }
        statsDirty = false
        let d = SharedConfig.defaults
        d.set(sessionBlocked, forKey: SharedConfig.Key.sessionBlocked)
        d.set(sessionQueries, forKey: SharedConfig.Key.sessionQueries)
        d.set(lifetimeBase + sessionBlocked, forKey: SharedConfig.Key.lifetimeBlocked)
        d.set(matcher.count, forKey: SharedConfig.Key.ruleCount)
    }
}
