import AdShieldCore
import SwiftUI
import UIKit

/// Live list of recent DNS lookups. Long-press or swipe a row to always allow or block it.
struct LogView: View {
    @EnvironmentObject private var vpn: VPNController
    @EnvironmentObject private var model: AppModel
    @State private var entries: [LogEntry] = []
    @State private var onlyBlocked = false
    private let ticker = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    private var shown: [LogEntry] { onlyBlocked ? entries.filter(\.blocked) : entries }

    var body: some View {
        List {
            Toggle("Only show blocked", isOn: $onlyBlocked)
            if shown.isEmpty {
                Text(vpn.isOn ? "Nothing yet. Open a game or streaming app." : "Turn protection on to see activity.")
                    .foregroundStyle(.secondary)
            }
            ForEach(shown) { entry in
                VStack(alignment: .leading, spacing: 2) {
                    Text(entry.domain)
                        .foregroundStyle(entry.blocked ? Color.red : Color.green)
                    Text("\(entry.blocked ? "Blocked" : "Allowed") · \(entry.time.formatted(date: .omitted, time: .standard))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .contextMenu { actions(for: entry.domain) }
                .swipeActions {
                    if entry.blocked {
                        Button("Allow") { change { model.allow(entry.domain) } }.tint(.green)
                    } else {
                        Button("Block") { change { model.block(entry.domain) } }.tint(.red)
                    }
                }
            }
        }
        .navigationTitle("Activity log")
        .task { await refresh() }
        .onReceive(ticker) { _ in Task { await refresh() } }
    }

    @ViewBuilder
    private func actions(for domain: String) -> some View {
        Button("Always allow this domain") { change { model.allow(domain) } }
        Button("Always block this domain") { change { model.block(domain) } }
        Button("Copy") { UIPasteboard.general.string = domain }
    }

    private func change(_ update: () -> Void) {
        update()
        Task {
            _ = await vpn.send(.reloadRules)
            await model.countRules()
        }
    }

    private func refresh() async {
        guard let data = await vpn.send(.fetchLog),
              let list = try? JSONDecoder().decode([LogEntry].self, from: data) else { return }
        entries = list
    }
}
