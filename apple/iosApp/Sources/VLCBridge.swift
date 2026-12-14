import UIKit
import Shared

/// Une la interfaz de Kotlin con el reproductor VLC de Swift: Kotlin avisa y aquí se abre la pantalla de vídeo.
enum VLCBridge {
    static func install() {
        PlayerBridge.shared.openVlc = { link, title, options in
            DispatchQueue.main.async {
                present(link: link, title: title, plan: PlaybackPlan.parse(options))
            }
        }
    }

    private static func present(link: String, title: String, plan: PlaybackPlan) {
        guard let url = URL(string: link), let host = topController() else { return }
        let player = VLCPlayerViewController(url: url, title: title, plan: plan)
        // El reproductor cuenta cada pocos segundos por dónde va para poder reanudar después.
        player.onProgress = { position, duration in
            PlayerBridge.shared.reportProgress(positionMs: Int64(position), durationMs: Int64(duration))
        }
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
