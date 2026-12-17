package app.nook.data

import app.nook.MainActivity
import app.nook.NookApp
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Keeps Nook up to date from GitHub Releases, so anyone who sideloaded it never has to reinstall by hand.
 *
 * Each release carries two files: the app itself ([APK]) and a short [MANIFEST] saying which version it is.
 * GitHub always points the newest release's files at the same web address, so Nook only looks in one place.
 *
 * On Android 12 and newer Nook can install its own update with no tap at all. On older versions Android still
 * shows a one-tap "update?" box, which [UpdateReceiver] brings to the front.
 */
class Updater(private val context: Context, private val source: () -> String) {

    data class Release(val versionCode: Long, val versionName: String, val sha256: String, val notes: String)

    sealed interface Result {
        data object UpToDate : Result
        /** Downloaded and handed to Android; on older versions the user still taps once. */
        data class Installing(val release: Release) : Result
        /** The user hasn't let Nook install apps yet. */
        data object NeedsPermission : Result
        data object Offline : Result
        /** No update address is set, so there's nothing to check. */
        data object NoSource : Result
    }

    val installed: Long
        get() = context.packageManager.getPackageInfo(context.packageName, 0).let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()
        }

    val versionName: String
        get() = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    fun mayInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** True only on an unmetered connection, so a big download never eats mobile data on its own. */
    private fun onWifi(): Boolean = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false

    /** The newer release on offer, or null if we're current or couldn't look. */
    suspend fun check(): Release? {
        val base = source().trim().trimEnd('/')
        if (base.isEmpty()) return null
        val json = try {
            Web.text("$base/$MANIFEST")
        } catch (e: IOException) {
            Log.w("Nook", "Couldn't check for updates: ${e.message}")
            return null
        }
        return parse(json)?.takeIf { it.versionCode > installed }
    }

    /**
     * Looks for an update and, if there is one, fetches and installs it. [auto] is the quiet background run, which
     * only downloads over Wi-Fi so it never spends mobile data by itself. [onStep] hears what it's doing, for a
     * status line: the download takes a while, so it's told how far along it is.
     */
    suspend fun update(auto: Boolean, onStep: (String) -> Unit = {}): Result =
        // One at a time: the start-up check and a tap on Check now would otherwise share one download file, and one
        // could delete it while the other was still checking it. A second one waits, then finds it's up to date.
        running.withLock { updateNow(auto, onStep) }

    private suspend fun updateNow(auto: Boolean, onStep: (String) -> Unit): Result {
        val base = source().trim().trimEnd('/')
        if (base.isEmpty()) return Result.NoSource
        if (!mayInstall()) return Result.NeedsPermission
        val release = check() ?: return Result.UpToDate
        if (auto && !onWifi()) return Result.Offline
        val file = try {
            onStep("Downloading version ${release.versionName}\u2026")
            download("$base/$APK") { percent -> onStep("Downloading version ${release.versionName}\u2026 $percent%") }
        } catch (e: IOException) {
            Log.w("Nook", "Couldn't download the update: ${e.message}")
            return Result.Offline
        }
        try {
            onStep("Checking the download\u2026")
            // Hashing a few hundred megabytes takes a while, so never on the main thread.
            val (hash, signer) = try {
                withContext(Dispatchers.IO) { sha256(file) to sameSigner(file) }
            } catch (e: IOException) {
                Log.w("Nook", "Couldn't read the update back: ${e.message}")
                return Result.Offline
            }
            if (hash != release.sha256.lowercase()) {
                Log.w("Nook", "The update didn't match its checksum, so it wasn't installed")
                return Result.Offline
            }
            if (!signer) {
                Log.w("Nook", "The update was signed by someone else, so it wasn't installed")
                return Result.Offline
            }
            hand(file)
        } finally {
            file.delete()
        }
        return Result.Installing(release)
    }

    /** Streams the download straight to a file, so the big APK never has to sit in memory at once. */
    private suspend fun download(url: String, onPercent: (Int) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val target = File(context.cacheDir, "update.apk")
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Nook smart display")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val size = connection.contentLengthLong
            connection.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var got = 0L
                    var told = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        got += n
                        // Once per whole percent, not for every piece.
                        if (size > 0) (got * 100 / size).toInt().let { if (it != told) { told = it; onPercent(it) } }
                    }
                }
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        } finally {
            connection.disconnect()
        }
        target
    }

    /** Hands the file to Android's installer, copying it across in small pieces. Android enforces a matching key. */
    private suspend fun hand(file: File) = withContext(Dispatchers.IO) {
        busy.value = true
        // Android closes Nook to replace it. Come back afterwards only if Nook was on screen, never over another app.
        val onScreen = (context.applicationContext as? NookApp)?.homeVisible?.value == true
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(REOPEN, onScreen).commit()
        try {
            commit(file)
        } catch (e: Exception) {
            busy.value = false
            throw e
        }
    }

    private fun commit(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("nook", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out, 64 * 1024) }
                session.fsync(out)
            }
            val intent = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val pending = PendingIntent.getBroadcast(context, id, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    /** Hashes the file in a stream, so a big APK is never held in memory to check it. */
    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Whether the downloaded file is signed with the same key as the copy that's running. */
    private fun sameSigner(file: File): Boolean = try {
        val mine = certificates(context.packageName, fromArchive = null)
        val theirs = certificates(file.path, fromArchive = file.path)
        mine.isNotEmpty() && mine == theirs
    } catch (e: Exception) {
        Log.w("Nook", "Couldn't check who signed the update: ${e.message}")
        false
    }

    private fun certificates(nameOrPath: String, fromArchive: String?): Set<String> {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val flag = PackageManager.GET_SIGNING_CERTIFICATES
            val pkg = if (fromArchive != null) pm.getPackageArchiveInfo(fromArchive, flag) else pm.getPackageInfo(nameOrPath, flag)
            pkg?.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            val flag = PackageManager.GET_SIGNATURES
            @Suppress("DEPRECATION")
            val pkg = if (fromArchive != null) pm.getPackageArchiveInfo(fromArchive, flag) else pm.getPackageInfo(nameOrPath, flag)
            @Suppress("DEPRECATION")
            pkg?.signatures
        }
        return info.orEmpty().map { sha256(it.toByteArray()) }.toSet()
    }

    companion object {
        /** Held while an update runs, across every Updater. */
        private val running = Mutex()
        private val busy = MutableStateFlow(false)

        /**
         * True from handing an update to Android until it's done, for the "Nook is updating" screen. A finished update
         * restarts Nook, which starts this at false again.
         */
        val installing: StateFlow<Boolean> = busy

        /** The installer answered without restarting Nook: it failed, or was turned down. */
        internal fun stopped() { busy.value = false }

        internal const val PREFS = "updater"
        internal const val REOPEN = "reopen"

        const val MANIFEST = "latest.json"
        const val APK = "Nook.apk"

        /** Filled in once Nook has a GitHub repo, e.g. https://github.com/you/nook/releases/latest/download */
        const val DEFAULT_SOURCE = "https://github.com/TB5776/nook/releases/latest/download"

        internal fun parse(json: String): Release? = try {
            val o = JSONObject(json)
            Release(o.getLong("versionCode"), o.optString("versionName"), o.getString("sha256"), o.optString("notes"))
        } catch (_: JSONException) {
            null
        }

        internal fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

/** Catches the installer's reply. On older Android it's a request to show the one-tap box; here we bring it up. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android's own box takes over from here, with its own "Installing…" once it's tapped.
                Updater.stopped()
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Log.w("Nook", "Couldn't show the update box: ${e.message}")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> { Log.i("Nook", "Update installed"); Updater.stopped() }
            else -> {
                Updater.stopped()
                context.getSharedPreferences(Updater.PREFS, Context.MODE_PRIVATE).edit().remove(Updater.REOPEN).apply()
                Log.w("Nook", "Update didn't install (status $status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            }
        }
    }

    companion object {
        const val ACTION = "app.nook.UPDATE_STATUS"
    }
}

/** Runs in the new copy once an update has replaced Nook, and reopens it if it was on screen before. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences(Updater.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(Updater.REOPEN, false)) return
        prefs.edit().remove(Updater.REOPEN).apply()
        try {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // Android can refuse an app opening itself from the background; pressing Home still brings Nook back.
            Log.w("Nook", "Couldn't reopen after updating: ${e.message}")
        }
    }
}
