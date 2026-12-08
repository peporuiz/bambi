import SwiftUI
import Shared

/// Envoltorio mínimo: coloca la interfaz hecha con Kotlin (Compose) en pantalla completa.
struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

@main
struct BambiApp: App {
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
