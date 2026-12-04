import SwiftUI

@main
struct AdShieldApp: App {
    @StateObject private var vpn = VPNController()
    @StateObject private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(vpn)
                .environmentObject(model)
                .tint(Color(red: 0.18, green: 0.49, blue: 0.20))
        }
    }
}
