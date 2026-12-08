import UIKit
import Shared

/// Une la interfaz de Kotlin con el reproductor VLC de Swift: Kotlin avisa y aquí se abre la pantalla de vídeo.
enum VLCBridge {
    static func install() {
        PlayerBridge.shared.openVlc = { link, title in
            DispatchQueue.main.async {
                present(link: link, title: title)
            }
        }
    }

    private static func present(link: String, title: String) {
        guard let url = URL(string: link), let host = topController() else { return }
        let player = VLCPlayerViewController(url: url, title: title)
        host.present(player, animated: true)
    }

    private static func topController() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first(where: { $0.activationState == .foregroundActive }) ?? scenes.first
        var top = scene?.windows.first(where: { $0.isKeyWindow })?.rootViewController ?? scene?.windows.first?.rootViewController
        while let presented = top?.presentedViewController {
            top = presented
        }
        return top
    }
}
