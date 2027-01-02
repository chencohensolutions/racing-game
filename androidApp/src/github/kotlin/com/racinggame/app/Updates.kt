package com.racinggame.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Gets new versions from the GitHub releases. With [automatic] on, a new version is downloaded on Wi-Fi while the
 * game is open, and installed when the player leaves the game from the home screen, so it never interrupts anything.
 * Android refuses an update that isn't signed with the game's own key. Only in the version from GitHub: Google Play updates its own.
 */
class Updates(context: Context) {
    sealed interface State {
        data object UpToDate : State
        class Found(val version: String) : State
        class Downloading(val version: String, val percent: Int) : State
        class Ready(val version: String) : State
        class Installing(val version: String) : State
        class Failed(val why: String) : State
    }

    private class Release(val version: String, val url: String, val sha256: String)

    private val context = context.applicationContext
    private val settings = this.context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val folder = File(this.context.cacheDir, "updates")
    private var release: Release? = null
    private var lastCheck = 0L
    private var busy = false

    var state by mutableStateOf<State>(State.UpToDate); private set
    var automatic by mutableStateOf(settings.getBoolean(AUTOMATIC, true)); private set

    /** Android asks for this once. Without it the game can't install anything. */
    private val mayInstall get() = context.packageManager.canRequestPackageInstalls()

    fun changeAutomatic() {
        automatic = !automatic
        settings.edit().putBoolean(AUTOMATIC, automatic).apply()
        if (!automatic) return
        if (!mayInstall) askToInstall()
        check(now = true)
    }

    /** The game came to the screen. */
    fun onShown() {
        current = this
        // Android's question was answered with no, or it never came back.
        if (state is State.Installing) release?.let { state = State.Ready(it.version) }
        check(now = false)
    }

    /** The game left the screen. [idle] is false when that could be in the middle of a race. */
    fun onHidden(idle: Boolean) {
        if (current === this) current = null
        if (idle && automatic && state is State.Ready && Build.VERSION.SDK_INT >= 31 && mayInstall) install()
    }

    /** The button on the home screen. */
    fun update() {
        when (state) {
            is State.Found -> if (mayInstall) download() else askToInstall()
            is State.Ready -> if (mayInstall) install() else askToInstall()
            is State.Failed -> check(now = true)
            else -> {}
        }
    }

    private fun askToInstall() {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun check(now: Boolean) {
        val time = SystemClock.elapsedRealtime()
        if (busy || state is State.Ready || !now && lastCheck != 0L && time - lastCheck < CHECK_EVERY) return
        lastCheck = time
        inBackground(
            // Being offline is normal for this game, so a check by itself never complains.
            failed = {
                // Look again the next time the game comes to the screen.
                lastCheck = 0L
                if (now) state = State.Failed("Can't reach GitHub")
            },
            action = { newest() },
        ) { found ->
            release = found
            state = if (found == null) State.UpToDate else State.Found(found.version)
            val network = context.getSystemService(ConnectivityManager::class.java)
            if (found != null && (fileOf(found).exists() || automatic && !network.isActiveNetworkMetered)) download()
        }
    }

    private fun download() {
        val wanted = release ?: return
        if (busy) return
        state = State.Downloading(wanted.version, 0)
        inBackground(failed = { state = State.Failed("The download failed") }, action = { fetch(wanted) }) { state = State.Ready(wanted.version) }
    }

    private fun install() {
        val wanted = release ?: return
        if (busy) return
        state = State.Installing(wanted.version)
        inBackground(failed = { state = State.Failed("The update failed") }, action = { handOver(fileOf(wanted)) }) {}
    }

    private fun <T> inBackground(failed: () -> Unit, action: () -> T, done: (T) -> Unit) {
        busy = true
        work.execute {
            val result = runCatching(action)
            main.post {
                busy = false
                result.onSuccess(done).onFailure {
                    Log.w("Racing", "Updates", it)
                    failed()
                }
            }
        }
    }

    /** The newest release, or null when this is it. */
    private fun newest(): Release? {
        val json = JSONObject(open(LATEST) { it.inputStream.bufferedReader().readText() })
        val version = json.getString("tag_name").removePrefix("v")
        val own = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        if (number(version) <= number(own)) {
            folder.deleteRecursively()
            return null
        }
        val files = json.getJSONArray("assets")
        val apk = (0 until files.length()).map { files.getJSONObject(it) }.first { it.getString("name") == "racing-game.apk" }
        val sum = apk.getString("digest")
        if (!sum.startsWith("sha256:")) throw IOException("No checksum")
        return Release(version, apk.getString("browser_download_url"), sum.removePrefix("sha256:"))
    }

    private fun fetch(release: Release) {
        val file = fileOf(release)
        if (file.exists() && sumOf(file) == release.sha256) return
        folder.deleteRecursively()
        folder.mkdirs()
        val part = File(folder, "part")
        open(release.url) { connection ->
            val size = connection.contentLengthLong
            connection.inputStream.use { from ->
                part.outputStream().use { to ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = 0
                    while (true) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        to.write(buffer, 0, n)
                        done += n
                        val percent = if (size > 0) (done * 100 / size).toInt() else 0
                        if (percent == shown) continue
                        shown = percent
                        main.post { if (state is State.Downloading) state = State.Downloading(release.version, percent) }
                    }
                }
            }
        }
        if (sumOf(part) != release.sha256) throw IOException("Wrong checksum")
        if (!part.renameTo(file)) throw IOException("Can't keep the download")
    }

    private fun handOver(file: File) {
        val installer = context.packageManager.packageInstaller
        for (old in installer.mySessions) runCatching { installer.abandonSession(old.sessionId) }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(file.length())
        // An app may update itself without a question, since Android 12.
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("game", 0, file.length()).use { to ->
                file.inputStream().use { it.copyTo(to) }
                session.fsync(to)
            }
            val answer = Intent(context, UpdateAnswer::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, 0, answer, flags).intentSender)
        }
    }

    internal fun answered(status: Int, question: Intent?) {
        val version = release?.version ?: return
        when {
            status == PackageInstaller.STATUS_PENDING_USER_ACTION && question != null ->
                context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            status == PackageInstaller.STATUS_FAILURE_ABORTED -> state = State.Ready(version)
            status != PackageInstaller.STATUS_SUCCESS -> state = State.Failed("Android refused the update (code $status)")
        }
    }

    private fun fileOf(release: Release) = File(folder, "${number(release.version)}.apk")

    private fun sumOf(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun <T> open(url: String, read: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode != 200) throw IOException("Answer ${connection.responseCode}")
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    internal companion object {
        private const val LATEST = "https://api.github.com/repos/chencohensolutions/racing-game/releases/latest"
        private const val AUTOMATIC = "automatic"
        private const val CHECK_EVERY = 60 * 60 * 1000L

        /** The one on the screen. */
        var current: Updates? = null; private set

        /** 0.20 is newer than 0.9. The same rule as versionCode in build.gradle.kts. */
        private fun number(version: String): Int {
            val parts = version.split(".").map { it.toIntOrNull() ?: throw IOException("Version $version") }
            return parts[0] * 1000 + parts.getOrElse(1) { 0 }
        }
    }
}

/** Android's answers while it installs an update. */
class UpdateAnswer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i("Racing", "Updates: status $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
        @Suppress("DEPRECATION")
        val question = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        // Away from the screen Android can't ask. The home screen offers the update again next time.
        Updates.current?.answered(status, question)
    }
}
