import SwiftUI
import UIKit
import ComposeApp

@main
struct iOSApp: App {
    init() {
        // CI launches the app on the simulator with --tph-selftest to run managed code on the
        // embedded Mono runtime (interpreter mode) and report through stdout, then exit.
        let arguments = ProcessInfo.processInfo.arguments
        if arguments.contains("--tph-selftest") {
            let code = MainViewControllerKt.runDarwinSelfTest()
            exit(code)
        }
        // CI experiment: download vanilla Terraria from terraria.org and try to start it.
        if let index = arguments.firstIndex(of: "--tph-terraria-trial"), index + 1 < arguments.count {
            let code = MainViewControllerKt.runTerrariaTrial(version: arguments[index + 1])
            exit(code)
        }
    }

    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea()
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
