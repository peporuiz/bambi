package bambi.apple

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.play
import platform.AVKit.AVPlayerViewController
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UIViewController
import platform.UIKit.UIPasteboard
import platform.posix.memcpy

actual fun openExternal(url: String): Boolean {
    val nsUrl = NSURL.URLWithString(url) ?: return false
    UIApplication.sharedApplication.openURL(nsUrl, emptyMap<Any?, Any?>(), null)
    return true
}

actual fun canOpen(url: String): Boolean {
    val nsUrl = NSURL.URLWithString(url) ?: return false
    return UIApplication.sharedApplication.canOpenURL(nsUrl)
}

/** La pantalla que está encima de todo ahora mismo (para poder mostrar el reproductor sobre ella). */
private fun topViewController(): UIViewController? {
    var top = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    return top
}

@OptIn(ExperimentalForeignApi::class)
actual fun canPlayEmbedded(url: String): Boolean =
    PlayerBridge.openVlc != null || ExternalPlayer.isNativeFormat(url)

@OptIn(ExperimentalForeignApi::class)
actual fun playEmbedded(url: String, title: String, introSkipSeconds: Int): Boolean {
    // Con VLC integrado (lo registra la parte Swift de la app) se abre ahí: reproduce MKV y subtítulos.
    PlayerBridge.openVlc?.let { show ->
        show(url, title, if (introSkipSeconds > 0) introSkipSeconds.toString() else "")
        return true
    }
    // Si no estuviera VLC, el reproductor de Apple, solo para MP4/HLS.
    if (!ExternalPlayer.isNativeFormat(url)) return false
    val nsUrl = NSURL.URLWithString(url) ?: return false
    val host = topViewController() ?: return false
    // Para que se oiga aunque el interruptor de silencio del iPhone esté activado.
    AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null)
    val player = AVPlayer.playerWithURL(nsUrl)
    val controller = AVPlayerViewController()
    controller.player = player
    controller.modalPresentationStyle = UIModalPresentationFullScreen
    host.presentViewController(controller, animated = true, completion = { player.play() })
    return true
}

actual fun readClipboard(): String? = UIPasteboard.generalPasteboard.string

actual fun copyToClipboard(text: String) {
    UIPasteboard.generalPasteboard.string = text
}

actual fun platformHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(Darwin) {
        config()
    }

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toKotlinBytes(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) {
        out.usePinned { pinned -> memcpy(pinned.addressOf(0), this.bytes, this.length) }
    }
    return out
}

actual fun readAsset(name: String): ByteArray? {
    // Los PNG van dentro de la app con extensión .pngdata: así Xcode no los convierte a su formato propio
    // (que Skia no sabe leer) y llegan tal cual.
    val file = if (name.endsWith(".png")) name.removeSuffix(".png") + ".pngdata" else name
    val dot = file.lastIndexOf('.')
    val base = if (dot > 0) file.substring(0, dot) else file
    val extension = if (dot > 0) file.substring(dot + 1) else null
    val path = NSBundle.mainBundle.pathForResource(base, extension) ?: return null
    return NSData.dataWithContentsOfFile(path)?.toKotlinBytes()
}

/** Fecha de hoy (en UTC) a partir de los segundos desde 1970, sin depender de más librerías. */
actual fun currentDateParts(): List<Int> {
    val days = kotlin.math.floor(NSDate().timeIntervalSince1970 / 86_400.0).toLong()
    // Días desde 1970 → año/mes/día (algoritmo de H. Hinnant).
    val z = days + 719_468
    val era = (if (z >= 0) z else z - 146_096) / 146_097
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
    val year = (yoe + era * 400 + (if (month <= 2) 1 else 0)).toInt()
    return listOf(year, month, day)
}

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

actual fun fontFamilyFromBytes(identity: String, data: ByteArray): FontFamily = FontFamily(Font(identity, data))

@OptIn(ExperimentalForeignApi::class)
actual object Storage {
    actual val location: String by lazy {
        val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: NSTemporaryDirectory()
        val dir = "$base/Bambi"
        NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
        dir
    }

    actual fun read(name: String): String? =
        NSData.dataWithContentsOfFile("$location/$name")?.toKotlinBytes()?.decodeToString()

    @OptIn(ExperimentalForeignApi::class)
    actual fun write(name: String, text: String) {
        val bytes = text.encodeToByteArray()
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned -> NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong()) }
        }
        data.writeToFile("$location/$name", true)
    }
}
