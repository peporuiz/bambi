package bambi.apple

import platform.Foundation.NSURL
import platform.UIKit.UIApplication

actual fun openExternal(url: String): Boolean {
    val nsUrl = NSURL.URLWithString(url) ?: return false
    UIApplication.sharedApplication.openURL(nsUrl, emptyMap<Any?, Any?>(), null)
    return true
}
