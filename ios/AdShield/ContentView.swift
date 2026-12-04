import AdShieldCore
import NetworkExtension
import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var vpn: VPNController
    @EnvironmentObject private var model: AppModel
    @State private var downloadResult: String?
    private let ticker = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationStack {
            List {
                Section {
                    VStack(spacing: 14) {
                        toggleButton
                        Text(vpn.isOn ? "Protection is ON" : "Protection is OFF").font(.title2.bold())
                        Text(statusDetail)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        HStack {
                            stat(model.sessionBlocked, "Blocked now")
                            stat(model.lifetimeBlocked, "All time")
                            stat(model.ruleCount, "Ad domains")
                        }
                        .padding(.top, 6)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                }

                Section("Filters") {
                    Toggle("Extended community lists", isOn: $model.useExtendedLists)
                        .onChange(of: model.useExtendedLists) { on in
                            Task {
                                if on && model.downloadedListCount == 0 { await download() }
                                await applyRules()
                            }
                        }
                    Button(model.downloading ? "Downloading…" : "Download / update extended lists") {
                        Task { await download(); await applyRules() }
                    }
                    .disabled(model.downloading)
                    Text(listsInfo).font(.footnote).foregroundStyle(.secondary)
                    Picker("DNS server", selection: $model.upstreamDNS) {
                        ForEach(SharedConfig.dnsChoices, id: \.address) { Text($0.label).tag($0.address) }
                    }
                    .onChange(of: model.upstreamDNS) { _ in Task { await applyRules() } }
                }

                Section("Tools") {
                    NavigationLink("Activity log (see what was blocked)") { LogView() }
                    NavigationLink("My allowed & blocked domains") { RulesView() }
                }

                Section("How it works") {
                    Text(Self.explanation).font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("AdShield")
            .onReceive(ticker) { _ in model.refreshStats() }
            .alert("Something went wrong", isPresented: Binding(
                get: { vpn.errorMessage != nil }, set: { if !$0 { vpn.errorMessage = nil } }
            )) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(vpn.errorMessage ?? "")
            }
            .alert(downloadResult ?? "", isPresented: Binding(
                get: { downloadResult != nil }, set: { if !$0 { downloadResult = nil } }
            )) {
                Button("OK", role: .cancel) {}
            }
        }
    }

    private var toggleButton: some View {
        Button {
            Task {
                if vpn.isOn {
                    await vpn.turnOff()
                } else {
                    await vpn.turnOn()
                }
            }
        } label: {
            VStack(spacing: 6) {
                Image(systemName: vpn.isOn ? "checkmark.shield.fill" : "shield.slash")
                    .font(.system(size: 54))
                Text(vpn.isOn ? "Turn off" : "Turn on").font(.headline)
            }
            .foregroundStyle(.white)
            .frame(width: 170, height: 170)
            .background(Circle().fill(vpn.isOn ? Color.accentColor : Color.gray))
        }
        .buttonStyle(.plain)
        .disabled(vpn.isBusy)
        .opacity(vpn.isBusy ? 0.6 : 1)
        .accessibilityLabel(vpn.isOn ? "Turn protection off" : "Turn protection on")
    }

    private func stat(_ value: Int, _ label: String) -> some View {
        VStack {
            Text(value.formatted()).font(.title3.bold().monospacedDigit())
            Text(label).font(.caption).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
    }

    private var statusDetail: String {
        switch vpn.status {
        case .connected: return "Blocking ads in all apps, including games and streaming apps"
        case .connecting, .reasserting: return "Starting…"
        case .disconnecting: return "Stopping…"
        default: return "Tap the shield to start blocking ads in games and streaming apps"
        }
    }

    private var listsInfo: String {
        let state: String
        if let date = model.listsUpdatedAt, model.downloadedListCount > 0 {
            state = "\(model.downloadedListCount) downloaded, updated \(date.formatted(.relative(presentation: .named)))"
        } else {
            state = "not downloaded yet"
        }
        return "The built-in list of game and streaming ad networks is always on. Extended lists (StevenBlack, AdAway): \(state)."
    }

    private func download() async {
        let ok = await model.downloadExtendedLists()
        downloadResult = ok > 0 ? "Updated \(ok) lists" : "Could not download lists. Check your connection."
    }

    private func applyRules() async {
        _ = await vpn.send(.reloadRules)
        await model.countRules()
    }

    static let explanation = """
    AdShield runs a private on-device VPN that only looks at domain lookups. When a game or app asks \
    for an ad server (AdMob, Unity Ads, AppLovin, ironSource, Vungle, Google IMA, FreeWheel…), it is \
    told the server does not exist, so the ad never loads. Nothing else goes through AdShield.

    Limits: iOS filters all apps together (picking single apps is only possible on managed devices). \
    Ads that come from the same servers as the video (YouTube, Twitch, Netflix and Disney+ ad tiers) \
    can't be removed by any DNS blocker without breaking playback. Rewarded ads ("watch an ad for coins") \
    will not give rewards while blocked. Only one VPN can be on at a time.
    """
}
