package app.rhythmdesk.mobile

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** A dismissible reminder owned separately from strict protection overlays. */
internal class WaterOverlay(private val context: Context, private val handler: Handler) {
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: LinearLayout? = null
    private val timeout = Runnable { hide() }
    fun show(seconds: Int): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        hide()
        val density = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding((24 * density).toInt(), (24 * density).toInt(), (24 * density).toInt(), (24 * density).toInt())
            setBackgroundColor(Color.rgb(12, 28, 45))
            addView(TextView(context).apply { text = "💧  Time to drink water"; textSize = 28f; gravity = Gravity.CENTER; setTextColor(Color.WHITE) })
            addView(TextView(context).apply { text = "Take a moment to hydrate."; textSize = 18f; gravity = Gravity.CENTER; setPadding(0, (20 * density).toInt(), 0, (20 * density).toInt()); setTextColor(Color.LTGRAY) })
            addView(Button(context).apply { text = "Done"; isAllCaps = false; minHeight = (48 * density).toInt(); setOnClickListener { hide() } })
        }
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        return try { windows.addView(root, params); view = root; handler.postDelayed(timeout, seconds.coerceIn(10, 120) * 1000L); true } catch (_: RuntimeException) { false }
    }
    fun hide() { handler.removeCallbacks(timeout); view?.let { try { windows.removeView(it) } catch (_: RuntimeException) { } }; view = null }
}
