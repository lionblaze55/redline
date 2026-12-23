package dev.redline.obd

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/** Project links shown in the About screen, and two small helpers used wherever a link or the version is shown. */
object Links {
    const val REPO = "https://github.com/lionblaze55/redline"
    const val ISSUES = "$REPO/issues"
    const val RELEASES = "$REPO/releases"
    /** Ko-fi page for donations; null hides the button. */
    val KOFI: String? = "https://ko-fi.com/lionblaze55"
}

/** The installed version, e.g. "0.5.3" ("" if Android can't say). */
fun Context.appVersion(): String = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""

/** Open a web page in the browser. Does nothing if the phone has no app that can. */
fun Context.openUrl(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
