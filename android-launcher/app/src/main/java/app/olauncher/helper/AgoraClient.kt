package app.olauncher.helper

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.olauncher.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Reads what to read right now from the user's own manga server. This is the only network code in the launcher:
 * it talks to the addresses below and nothing else.
 */
object AgoraClient {
    data class Item(val title: String, val chapter: String, val page: Int, val total: Int, val unread: Int)
    data class Result(val mode: String, val items: List<Item>, val backlog: Int)

    private val LOCAL = listOf("http://Julios-Mac-mini.local:8766", "http://192.168.15.4:8766")
    private const val REFRESH_MS = 10 * 60 * 1000L
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var lastFetch = 0L

    private fun parse(json: String): Result? = try {
        val o = JSONObject(json)
        val arr = o.getJSONArray("items")
        Result(
            mode = o.optString("mode"),
            items = (0 until arr.length()).map {
                val i = arr.getJSONObject(it)
                Item(i.getString("title"), i.optString("chapter"), i.optInt("page"), i.optInt("total"), i.optInt("unread"))
            },
            backlog = o.optInt("backlog")
        )
    } catch (e: Exception) {
        null
    }

    /** Last answer, shown instantly while a fresh one is on its way. */
    fun cached(context: Context): Result? =
        context.getSharedPreferences("agora", Context.MODE_PRIVATE).getString("json", null)?.let { parse(it) }

    private fun fetch(base: String, timeoutMs: Int): String? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(base.trimEnd('/') + "/api/agora").openConnection() as HttpURLConnection
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            if (BuildConfig.MANGA_TOKEN.isNotEmpty()) c.setRequestProperty("X-Manga-Token", BuildConfig.MANGA_TOKEN)
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }

    /** Fetches in the background, at most every few minutes, and calls back on the main thread (null = unreachable). */
    fun refresh(context: Context, force: Boolean = false, onDone: (Result?) -> Unit) {
        val now = System.currentTimeMillis()
        if (!force && now - lastFetch < REFRESH_MS) return
        lastFetch = now
        val appContext = context.applicationContext
        executor.execute {
            // home Wi-Fi first (fast), then the public address
            val candidates = LOCAL.map { it to 1500 } +
                    (if (BuildConfig.MANGA_REMOTE.isNotEmpty()) listOf(BuildConfig.MANGA_REMOTE to 6000) else emptyList())
            var json: String? = null
            for ((base, timeout) in candidates) {
                json = fetch(base, timeout)
                if (json != null && parse(json) != null) break
                json = null
            }
            if (json == null) lastFetch = 0L // let the next resume try again
            else appContext.getSharedPreferences("agora", Context.MODE_PRIVATE).edit().putString("json", json).apply()
            main.post { onDone(json?.let { parse(it) }) }
        }
    }
}
