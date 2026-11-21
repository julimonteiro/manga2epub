package app.olauncher.helper

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Current temperature from Open-Meteo (free, no account). Only the approximate position is sent, rounded to
 * one decimal place (about 11 km), and nothing else identifies the phone.
 */
object WeatherClient {
    private const val REFRESH_MS = 30 * 60 * 1000L
    private const val MAX_AGE_MS = 3 * 60 * 60 * 1000L
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var lastFetch = 0L

    fun hasPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Last known temperature, e.g. "24", while it is still recent enough to be useful. */
    fun cached(context: Context): String? {
        val p = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong("ts", 0) > MAX_AGE_MS) return null
        return if (p.contains("temp")) p.getInt("temp", 0).toString() else null
    }

    fun refresh(context: Context, onDone: (String?) -> Unit) {
        if (!hasPermission(context)) return
        val now = System.currentTimeMillis()
        if (now - lastFetch < REFRESH_MS) return
        lastFetch = now
        val appContext = context.applicationContext
        locate(appContext) { location ->
            if (location == null) {
                lastFetch = 0L
                return@locate
            }
            executor.execute {
                val temp = fetch(location)
                if (temp == null) lastFetch = 0L
                else appContext.getSharedPreferences("weather", Context.MODE_PRIVATE).edit()
                    .putInt("temp", temp).putLong("ts", System.currentTimeMillis()).apply()
                main.post { onDone(temp?.toString()) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun locate(context: Context, done: (Location?) -> Unit) {
        try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val last = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
            if (last != null) return done(last)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, executor) { done(it) }
            else done(null)
        } catch (e: Exception) {
            done(null)
        }
    }

    private fun fetch(location: Location): Int? {
        var c: HttpURLConnection? = null
        return try {
            val url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f&current=temperature_2m&timezone=auto",
                location.latitude, location.longitude
            )
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 6000
            c.readTimeout = 6000
            if (c.responseCode != 200) return null
            val body = c.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body).getJSONObject("current").getDouble("temperature_2m").roundToInt()
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }
}
