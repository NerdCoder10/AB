import AdShieldCore
import Foundation
import NetworkExtension

/// Installs, starts and stops the AdShield tunnel, and talks to it while it runs.
@MainActor
final class VPNController: ObservableObject {
    @Published private(set) var status: NEVPNStatus = .invalid
    @Published var errorMessage: String?

    private var manager: NETunnelProviderManager?
    private var observer: NSObjectProtocol?

    var isOn: Bool { status == .connected || status == .connecting || status == .reasserting }
    var isBusy: Bool { status == .connecting || status == .disconnecting || status == .reasserting }

    private var tunnelBundleID: String {
        (Bundle.main.bundleIdentifier ?? "com.adshield.app") + ".PacketTunnel"
    }

    init() {
        observer = NotificationCenter.default.addObserver(
            forName: .NEVPNStatusDidChange, object: nil, queue: .main
        ) { [weak self] note in
            guard let connection = note.object as? NEVPNConnection else { return }
            let newStatus = connection.status
            let id = ObjectIdentifier(connection)
            Task { @MainActor in
                guard let self else { return }
                // Ignore status changes of other VPN apps' configurations.
                if let current = self.manager?.connection, ObjectIdentifier(current) != id { return }
                self.status = newStatus
            }
        }
        Task { await load() }
    }

    func load() async {
        do {
            manager = try await Self.loadManagers().first
            status = manager?.connection.status ?? .invalid
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func turnOn() async {
        do {
            let m = manager ?? NETunnelProviderManager()
            let proto = (m.protocolConfiguration as? NETunnelProviderProtocol) ?? NETunnelProviderProtocol()
            proto.providerBundleIdentifier = tunnelBundleID
            proto.serverAddress = "On-device ad blocker"
            m.protocolConfiguration = proto
            m.localizedDescription = "AdShield"
            m.isEnabled = true
            // Keep protection on: iOS reconnects automatically after reboots and network changes.
            m.onDemandRules = [NEOnDemandRuleConnect()]
            m.isOnDemandEnabled = true
            try await Self.save(m) // shows the iOS "Add VPN Configuration" prompt the first time
            try await Self.reload(m)
            try m.connection.startVPNTunnel()
            manager = m
            status = m.connection.status
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func turnOff() async {
        guard let m = manager else { return }
        do {
            m.isOnDemandEnabled = false // otherwise iOS would turn it right back on
            try await Self.save(m)
            m.connection.stopVPNTunnel()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// Sends a message to the running tunnel. Returns nil if it isn't running.
    func send(_ message: SharedConfig.Message) async -> Data? {
        guard status == .connected, let session = manager?.connection as? NETunnelProviderSession else { return nil }
        return await withCheckedContinuation { continuation in
            do {
                try session.sendProviderMessage(Data([message.rawValue])) { continuation.resume(returning: $0) }
            } catch {
                continuation.resume(returning: nil)
            }
        }
    }

    // MARK: - Callback wrappers

    private static func loadManagers() async throws -> [NETunnelProviderManager] {
        try await withCheckedThrowingContinuation { continuation in
            NETunnelProviderManager.loadAllFromPreferences { managers, error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume(returning: managers ?? []) }
            }
        }
    }

    private static func save(_ m: NETunnelProviderManager) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            m.saveToPreferences { error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume() }
            }
        }
    }

    private static func reload(_ m: NETunnelProviderManager) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            m.loadFromPreferences { error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume() }
            }
        }
    }
}
