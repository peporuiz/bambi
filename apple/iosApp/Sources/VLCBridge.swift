import UIKit
import Shared

/// Une la interfaz de Kotlin con el reproductor VLC de Swift: Kotlin avisa y aquí se abre la pantalla de vídeo.
enum VLCBridge {
    /// El reproductor que está abierto ahora mismo (para mandarle tiempos nuevos desde Kotlin).
    private static weak var current: VLCPlayerViewController?

    static func install() {
        PlayerBridge.shared.openVlc = { link, title, options in
            DispatchQueue.main.async {
                present(link: link, title: title, plan: PlaybackPlan.parse(options))
            }
        }
        // Avisos de Kotlin para mostrar dentro del reproductor.
        PlayerBridge.shared.notice = { text in
            DispatchQueue.main.async {
                current?.handleNotice(text)
            }
        }
        // Descargas al dispositivo: Kotlin pide empezar, cancelar o borrar y Swift lo hace en segundo plano.
        PlayerBridge.shared.startDownload = { id, link, fileName in
            DownloadManager.shared.start(id: id, link: link, fileName: fileName)
        }
        PlayerBridge.shared.cancelDownload = { id in
            DownloadManager.shared.cancel(id: id)
        }
        PlayerBridge.shared.deleteDownload = { fileName in
            DownloadManager.shared.delete(fileName: fileName)
        }
        DownloadManager.shared.restore()
        // Subtítulos en español descargados por Kotlin (ruta del archivo .srt).
        PlayerBridge.shared.attachSubtitle = { path in
            DispatchQueue.main.async {
                current?.attachSubtitle(path: path)
            }
        }
        // Kotlin manda tiempos de saltar más ajustados cuando ya sabe cuánto dura el vídeo.
        PlayerBridge.shared.updatePlan = { json in
            DispatchQueue.main.async {
                current?.applyPlan(PlaybackPlan.parse(json))
            }
        }
    }

    private static func present(link: String, title: String, plan: PlaybackPlan) {
        guard let url = URL(string: link) else { return }
        // Si ya hay un reproductor en pantalla (se pulsó "Siguiente episodio"), el vídeo nuevo entra en él.
        if let open = current, open.viewIfLoaded?.window != nil {
            open.switchTo(url: url, title: title, plan: plan)
            return
        }
        guard let host = topController() else { return }
        let player = VLCPlayerViewController(url: url, title: title, plan: plan)
        // El reproductor cuenta cada pocos segundos por dónde va para poder reanudar después.
        player.onProgress = { position, duration in
            PlayerBridge.shared.reportProgress(positionMs: Int64(position), durationMs: Int64(duration))
        }
        player.onDuration = { duration in
            PlayerBridge.shared.reportDuration(durationMs: Int64(duration))
        }
        player.onNext = {
            PlayerBridge.shared.requestNext()
        }
        player.onNeedSubtitles = {
            PlayerBridge.shared.requestSubtitles()
        }
        current = player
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
