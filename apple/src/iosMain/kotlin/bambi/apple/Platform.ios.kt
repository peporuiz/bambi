package bambi.apple

import platform.Foundation.NSCharacterSet
import platform.Foundation.characterSetWithCharactersInString
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.stringByAddingPercentEncodingWithAllowedCharacters
import platform.UIKit.UIApplication

actual fun openExternal(url: String): Boolean {
    val nsUrl = NSURL.URLWithString(url) ?: return false
    UIApplication.sharedApplication.openURL(nsUrl, emptyMap<Any?, Any?>(), null)
    return true
}

@Suppress("CAST_NEVER_SUCCEEDS")
actual fun encodeUrl(value: String): String {
    // Se dejan sin codificar solo letras, números y -._~ ; todo lo demás (:, /, ?, & …) se codifica.
    val allowed = NSCharacterSet.characterSetWithCharactersInString(
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~",
    )
    return (value as NSString).stringByAddingPercentEncodingWithAllowedCharacters(allowed) ?: value
}
