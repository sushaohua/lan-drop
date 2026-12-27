import SwiftUI

@main
struct LanDropApp: App {
    @StateObject private var viewModel = LanDropViewModel()

    var body: some Scene {
        WindowGroup {
            ContentView(viewModel: viewModel)
        }
    }
}
