package app.olauncher.helper

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Self-update from the user's own machine on the local network.
 * Downloads the APK, checks that it is this app, and hands it to the system installer.
 * Android itself refuses to install it unless it is signed with the same key as the installed app.
 */
object Updater {
    private val SOURCES = listOf(
        "http://Julios-Mac-mini.local:8777/l.apk",
        "http://192.168.15.4:8777/l.apk",
    )

    private val main = Handler(Looper.getMainLooper())

    /** Calls back on the main thread with a stage: "downloading", "installing", "needs_permission", "failed". */
    fun run(context: Context, onStage: (String) -> Unit) {
        val ctx = context.applicationContext
        onStage("downloading")
        thread(name = "updater") {
            val file = download(ctx)
            main.post {
                if (file == null) {
                    onStage("failed")
                    return@post
                }
                if (!ctx.packageManager.canRequestPackageInstalls()) {
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { ctx.startActivity(intent) } catch (_: Exception) {}
                    onStage("needs_permission")
                    return@post
                }
                try {
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".update", file)
                    val install = Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(install)
                    onStage("installing")
                } catch (e: Exception) {
                    onStage("failed")
                }
            }
        }
    }

    private fun download(ctx: Context): File? {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        val target = File(dir, "launcher.apk")
        for (source in SOURCES) {
            try {
                val conn = URL(source).openConnection() as HttpURLConnection
                conn.connectTimeout = 4000
                conn.readTimeout = 15000
                if (conn.responseCode != 200) { conn.disconnect(); continue }
                conn.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
                conn.disconnect()
                val info = ctx.packageManager.getPackageArchiveInfo(target.absolutePath, 0)
                if (info?.packageName == ctx.packageName) return target
                target.delete()
            } catch (_: Exception) {
                target.delete()
            }
        }
        return null
    }
}
