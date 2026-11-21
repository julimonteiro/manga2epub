package app.olauncher.helper

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.appcompat.app.AlertDialog
import app.olauncher.R
import app.olauncher.data.Prefs
import java.net.URLEncoder

/** Web search through the browser the user picked the first time. Nothing is sent from the launcher itself. */
object Browsers {
    private val ENGINES = listOf("https://www.google.com/search?q=", "https://duckduckgo.com/?q=")
    private val DOMAIN = Regex("^(https?://)?[\\w-]+(\\.[\\w-]+)+(:\\d+)?(/\\S*)?$", RegexOption.IGNORE_CASE)

    fun engineName(context: Context, prefs: Prefs) =
        context.getString(if (prefs.searchEngine == 1) R.string.engine_duck else R.string.engine_google)

    private fun installed(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        return pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .filter { it.first != context.packageName }
            .sortedBy { it.second.lowercase() }
    }

    fun browserLabel(context: Context, prefs: Prefs): String? = try {
        if (prefs.browserPackage.isBlank()) null
        else context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(prefs.browserPackage, 0)).toString()
    } catch (e: Exception) {
        null
    }

    /** Asks which browser to use (also used from settings to change it). */
    fun choose(context: Context, prefs: Prefs, onChosen: () -> Unit) {
        val browsers = installed(context)
        if (browsers.isEmpty()) return
        AlertDialog.Builder(context, R.style.OlAlertDialog)
            .setTitle(R.string.choose_browser)
            .setItems(browsers.map { it.second }.toTypedArray()) { _, which ->
                prefs.browserPackage = browsers[which].first
                onChosen()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun open(context: Context, prefs: Prefs, query: String): Boolean {
        val text = query.trim()
        val url = if (DOMAIN.matches(text) && !text.contains(' '))
            (if (text.startsWith("http", true)) text else "https://$text")
        else ENGINES[prefs.searchEngine.coerceIn(0, 1)] + URLEncoder.encode(text, "UTF-8")
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(prefs.browserPackage).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Searches now, or asks for the browser first when none was chosen yet (or it was uninstalled). */
    fun search(context: Context, prefs: Prefs, query: String, onOpened: () -> Unit = {}) {
        if (query.isBlank()) return
        if (browserLabel(context, prefs) == null) {
            choose(context, prefs) { if (open(context, prefs, query)) onOpened() }
        } else if (open(context, prefs, query)) onOpened()
    }
}
