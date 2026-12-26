package dev.redline.obd

import android.os.Build
import dev.redline.obd.core.update.ReleaseInfo
import dev.redline.obd.core.update.UpdateInfo
import dev.redline.obd.core.update.Updates
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * Checks GitHub for a newer release of Redline. Asks the public releases API once when the app
 * opens (if "Check for updates on launch" is on) and whenever the user taps "Check now" in
 * Settings › Updates. Nothing is sent except the request itself; no account or token is used.
 *
 * The result is a [State] the UI watches: the popup in RedlineRoot and the Updates section in
 * Settings both read it. Downloading is left to the browser via the release's APK link.
 */
class UpdateChecker(private val scope: CoroutineScope, private val installedVersion: String) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val info: UpdateInfo) : State
        data class Failed(val message: String) : State
    }

    @Volatile private var lastCheckMs = 0L
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /**
     * True when the launch check found an update and the popup hasn't been answered yet. "Check now"
     * in Settings shows its result right there, so it never sets this.
     */
    private val _popup = MutableStateFlow(false)
    val popup: StateFlow<Boolean> = _popup
    fun popupAnswered() { _popup.value = false }
    @Volatile private var launchChecked = false

    val installed get() = installedVersion

    /** False under Robolectric (screenshot tests), so tests never reach the network. */
    val enabled = Build.FINGERPRINT != "robolectric"

    /** For tests and previews: show a result without asking GitHub. */
    internal fun setStateForTest(s: State, popup: Boolean = false) { _state.value = s; _popup.value = popup }

    /** The once-per-launch check. Later calls do nothing. */
    fun checkOnLaunch() {
        if (launchChecked) return
        launchChecked = true
        check(fromLaunch = true)
    }

    /**
     * The app has come to the front. Phones keep apps alive for days, so "once per launch" alone
     * can leave someone several versions behind; look again if the last look was over 12 hours ago.
     */
    fun checkIfStale() {
        if (launchChecked && System.currentTimeMillis() - lastCheckMs > 12 * 3600_000L) check(fromLaunch = true)
    }

    fun check(fromLaunch: Boolean = false) {
        if (_state.value == State.Checking) return
        lastCheckMs = System.currentTimeMillis()
        _state.value = State.Checking
        scope.launch(Dispatchers.IO) {
            _state.value = runCatching { fetch() }.fold(
                onSuccess = { list -> Updates.newer(list, installedVersion)?.let { State.Available(it) } ?: State.UpToDate },
                onFailure = { State.Failed(if (it is IOException) "no connection to GitHub" else it.message ?: "something went wrong") },
            )
            if (fromLaunch && _state.value is State.Available) _popup.value = true
        }
    }

    private fun fetch(): List<ReleaseInfo> {
        val c = URL(API).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Redline/$installedVersion")
            when (c.responseCode) {
                200 -> {}
                403, 429 -> error("GitHub is limiting requests; try again in a while")
                else -> error("GitHub answered ${c.responseCode}")
            }
            val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
            return (0 until arr.length()).map { arr.getJSONObject(it) }
                .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
                .map { o ->
                    val assets = o.optJSONArray("assets")
                    val apk = assets?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                        ?.firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url")
                    ReleaseInfo(o.optString("tag_name"), o.optString("body"), apk, o.optString("html_url"))
                }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val API = "https://api.github.com/repos/lionblaze55/redline/releases?per_page=20"
        const val RELEASES_PAGE = "https://github.com/lionblaze55/redline/releases"
    }
}
