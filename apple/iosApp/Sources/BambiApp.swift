import SwiftUI
import Shared

/// Envoltorio mínimo: coloca la interfaz hecha con Kotlin (Compose) en pantalla completa.
struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

/// iOS despierta la app cuando terminan descargas en segundo plano y hay que avisarle de que ya se ha atendido.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     handleEventsForBackgroundURLSession identifier: String,
                     completionHandler: @escaping () -> Void) {
        DownloadManager.shared.backgroundCompletion = completionHandler
        DownloadManager.shared.restore()
    }
}

@main
struct BambiApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    init() {
        VLCBridge.install()
    }

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea(.all)
                .background(Color(red: 14 / 255, green: 14 / 255, blue: 16 / 255))
        }
    }
}
