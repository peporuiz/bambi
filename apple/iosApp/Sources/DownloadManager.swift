import UIKit
import Shared

/// Descarga películas y capítulos al propio iPhone o iPad para verlos sin conexión.
/// Usa una sesión en segundo plano de iOS: la descarga sigue aunque cierres la app o bloquees la pantalla.
final class DownloadManager: NSObject, URLSessionDownloadDelegate {
    static let shared = DownloadManager()

    /// iOS entrega aquí el aviso de "he terminado cosas en segundo plano" (lo pide el AppDelegate).
    var backgroundCompletion: (() -> Void)?

    private var lastReport: [String: Date] = [:]
    private let lock = NSLock()

    private lazy var session: URLSession = {
        let id = (Bundle.main.bundleIdentifier ?? "com.shieldstream.bambi.ios") + ".downloads"
        let config = URLSessionConfiguration.background(withIdentifier: id)
        config.isDiscretionary = false
        config.sessionSendsLaunchEvents = true
        config.allowsCellularAccess = true
        config.timeoutIntervalForResource = 60 * 60 * 24 * 3
        return URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }()

    /// Carpeta donde se guardan los vídeos: dentro de los datos de la app y fuera de las copias de seguridad.
    static func folder() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory())
        var dir = base.appendingPathComponent("Bambi", isDirectory: true).appendingPathComponent("Downloads", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? dir.setResourceValues(values)
        return dir
    }

    /// Se llama al abrir la app: reengancha las descargas que seguían en marcha y se lo cuenta a Kotlin.
    func restore() {
        session.getAllTasks { tasks in
            let active = tasks.compactMap { task -> String? in
                guard task.state == .running || task.state == .suspended else { return nil }
                return task.taskDescription?.components(separatedBy: "|").first
            }
            DispatchQueue.main.async {
                PlayerBridge.shared.downloadsActive(ids: active.joined(separator: ","))
            }
        }
    }

    func start(id: String, link: String, fileName: String) {
        guard let url = URL(string: link) else {
            report(failed: id, message: "El enlace de descarga no es válido.")
            return
        }
        let task = session.downloadTask(with: url)
        task.taskDescription = id + "|" + fileName
        task.resume()
    }

    func cancel(id: String) {
        session.getAllTasks { tasks in
            for task in tasks where task.taskDescription?.hasPrefix(id + "|") == true {
                task.cancel()
            }
        }
    }

    func delete(fileName: String) {
        guard !fileName.isEmpty, !fileName.contains("/") else { return }
        try? FileManager.default.removeItem(at: DownloadManager.folder().appendingPathComponent(fileName))
    }

    // MARK: - Avisos a Kotlin (siempre en el hilo principal)

    private func report(failed id: String, message: String) {
        DispatchQueue.main.async {
            PlayerBridge.shared.downloadFailed(id: id, message: message)
        }
    }

    private func parse(_ task: URLSessionTask) -> (id: String, fileName: String)? {
        guard let text = task.taskDescription else { return nil }
        let parts = text.components(separatedBy: "|")
        guard parts.count == 2 else { return nil }
        return (parts[0], parts[1])
    }

    // MARK: - URLSessionDownloadDelegate

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        guard let info = parse(downloadTask) else { return }
        // Como mucho un aviso por segundo y descarga (iOS avisa muchísimas veces).
        lock.lock()
        let now = Date()
        let last = lastReport[info.id] ?? .distantPast
        let due = now.timeIntervalSince(last) >= 1
        if due { lastReport[info.id] = now }
        lock.unlock()
        guard due else { return }
        let total = max(0, totalBytesExpectedToWrite)
        DispatchQueue.main.async {
            PlayerBridge.shared.downloadProgress(id: info.id, received: totalBytesWritten, total: total)
        }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard let info = parse(downloadTask) else { return }
        if let http = downloadTask.response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            report(failed: info.id, message: "El servidor respondió con el error \(http.statusCode). Prueba otra fuente.")
            return
        }
        let destination = DownloadManager.folder().appendingPathComponent(info.fileName)
        do {
            try? FileManager.default.removeItem(at: destination)
            try FileManager.default.moveItem(at: location, to: destination)
            var size: Int64 = 0
            if let attributes = try? FileManager.default.attributesOfItem(atPath: destination.path),
               let number = attributes[.size] as? NSNumber {
                size = number.int64Value
            }
            DispatchQueue.main.async {
                PlayerBridge.shared.downloadFinished(id: info.id, bytes: size)
            }
        } catch {
            report(failed: info.id, message: "No se pudo guardar el vídeo en el dispositivo (¿falta espacio?).")
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error = error, let info = parse(task) else { return }
        let code = (error as NSError).code
        // Cancelada a propósito (el usuario pulsó «Cancelar»): no es un fallo.
        if code == NSURLErrorCancelled { return }
        report(failed: info.id, message: "La descarga se ha cortado: " + error.localizedDescription)
    }

    func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        DispatchQueue.main.async {
            self.backgroundCompletion?()
            self.backgroundCompletion = nil
        }
    }
}
