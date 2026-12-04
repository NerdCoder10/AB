import AdShieldCore
import SwiftUI

/// The user's own allow and block rules.
struct RulesView: View {
    @EnvironmentObject private var vpn: VPNController
    @EnvironmentObject private var model: AppModel
    @State private var newDomain = ""

    var body: some View {
        List {
            Section {
                HStack {
                    TextField("Block a domain, e.g. ads.example.com", text: $newDomain)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    Button("Add") {
                        model.block(newDomain)
                        newDomain = ""
                        apply()
                    }
                    .disabled(HostsParser.parseLine(newDomain) == nil)
                }
            }
            Section("Always allowed") {
                if model.allowlist.isEmpty { Text("None").foregroundStyle(.secondary) }
                ForEach(model.allowlist.sorted(), id: \.self) { Text($0) }
                    .onDelete { offsets in
                        let sorted = model.allowlist.sorted()
                        let remove = Set(offsets.map { sorted[$0] })
                        model.allowlist.removeAll { remove.contains($0) }
                        apply()
                    }
            }
            Section("Always blocked") {
                if model.customBlocked.isEmpty { Text("None").foregroundStyle(.secondary) }
                ForEach(model.customBlocked.sorted(), id: \.self) { Text($0) }
                    .onDelete { offsets in
                        let sorted = model.customBlocked.sorted()
                        let remove = Set(offsets.map { sorted[$0] })
                        model.customBlocked.removeAll { remove.contains($0) }
                        apply()
                    }
            }
        }
        .navigationTitle("My rules")
    }

    private func apply() {
        Task {
            _ = await vpn.send(.reloadRules)
            await model.countRules()
        }
    }
}
