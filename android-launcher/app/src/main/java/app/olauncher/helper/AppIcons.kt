package app.olauncher.helper

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.util.LruCache
import android.widget.ImageView
import java.util.concurrent.Executors

/** Loads launcher icons through LauncherApps so apps of the work profile carry the system work badge. */
object AppIcons {
    private val cache = LruCache<String, Drawable.ConstantState>(800)
    private val executor = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    private fun key(appPackage: String, user: UserHandle) = "$appPackage|$user"

    private const val SIZE = 192
    private const val FRAME_COLOR = 0xFF202023.toInt()

    // One squircle for every icon (a superellipse), like the icon frames of One UI
    private val squircle: Path by lazy {
        val path = Path()
        val c = SIZE / 2f
        val n = 4.0
        for (i in 0..180) {
            val t = Math.PI * 2 * i / 180
            val cos = Math.cos(t)
            val sin = Math.sin(t)
            val x = c + c * Math.signum(cos).toFloat() * Math.pow(Math.abs(cos), 2.0 / n).toFloat()
            val y = c + c * Math.signum(sin).toFloat() * Math.pow(Math.abs(sin), 2.0 / n).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        path
    }

    /** Draws any icon into the shared squircle. Adaptive icons are cropped, legacy ones sit on a neutral frame. */
    private fun shaped(context: Context, icon: Drawable): Drawable {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.save()
        canvas.clipPath(squircle)
        if (icon is AdaptiveIconDrawable) {
            // Draw the two layers ourselves: drawing the whole adaptive drawable would apply the system mask and
            // its own scaling a second time. Layers live on a 108 dp canvas of which the inner 72 dp is the icon.
            val pad = (SIZE * (108f / 72f - 1f) / 2f).toInt()
            icon.background?.let {
                it.setBounds(-pad, -pad, SIZE + pad, SIZE + pad)
                it.draw(canvas)
            }
            icon.foreground?.let {
                it.setBounds(-pad, -pad, SIZE + pad, SIZE + pad)
                it.draw(canvas)
            }
        } else {
            canvas.drawPaint(Paint().apply { color = FRAME_COLOR })
            val inset = (SIZE * 0.14f).toInt()
            icon.setBounds(inset, inset, SIZE - inset, SIZE - inset)
            icon.draw(canvas)
        }
        canvas.restore()
        return BitmapDrawable(context.resources, bitmap)
    }

    private fun loadBlocking(context: Context, appPackage: String, user: UserHandle): Drawable? {
        if (appPackage.isEmpty()) return null
        return try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val raw = launcherApps.getActivityList(appPackage, user).firstOrNull()?.getIcon(0) ?: return null
            // shape first, then add the system work badge on top so the briefcase is never cropped away
            val drawable = context.packageManager.getUserBadgedIcon(shaped(context, raw), user)
            drawable.constantState?.let { cache.put(key(appPackage, user), it) }
            drawable
        } catch (e: Exception) {
            null
        }
    }

    /** Sets the icon right away when cached, otherwise loads it off the main thread. */
    fun loadInto(view: ImageView, appPackage: String, user: UserHandle) {
        val k = key(appPackage, user)
        view.tag = k
        val hit = cache.get(k)
        if (hit != null) {
            view.setImageDrawable(hit.newDrawable())
            return
        }
        view.setImageDrawable(null)
        val appContext = view.context.applicationContext
        executor.execute {
            val drawable = loadBlocking(appContext, appPackage, user)
            main.post { if (view.tag == k) view.setImageDrawable(drawable?.constantState?.newDrawable() ?: drawable) }
        }
    }

    /** Warms the cache for a whole list so scrolling never waits for an icon. */
    fun prefetch(context: Context, apps: List<Pair<String, UserHandle>>) {
        val appContext = context.applicationContext
        executor.execute {
            for ((pkg, user) in apps) {
                if (cache.get(key(pkg, user)) == null) loadBlocking(appContext, pkg, user)
            }
        }
    }

    fun clear() = cache.evictAll()
}
