import Darwin
import SwiftUI
import UIKit
import ComposeApp

@main
struct iOSApp: App {
    init() {
        // Writes Documents/tML Pocket Hoster/crash.log on a fatal signal (including Mono/native crashes).
        MainViewControllerKt.installCrashLog()
        let arguments = ProcessInfo.processInfo.arguments
        #if DEBUG
        // CI-only: prove the crash handler writes the log, then let the process die as a real crash would.
        if arguments.contains("--tph-crash-test") {
            abort()
        }
        #endif
        // CI launches the app on the simulator with --tph-selftest to run managed code on the
        // embedded Mono runtime (interpreter mode) and report through stdout, then exit.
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
