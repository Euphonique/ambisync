package app.ambisync.quick

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.R
import app.ambisync.ui.theme.AmbiSyncTheme

/**
 * Small notice that slides in at the top right for a few seconds (e.g. "AmbiSync aus", DRM hint),
 * in the style of the quick menu and with the AmbiSync symbol. Shown via the key service's
 * accessibility overlay; never takes focus or touches.
 */
class NoticeOverlay(private val service: AccessibilityService) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: ComposeView? = null
    private var lifecycle: OverlayLifecycleOwner? = null
    private val text = mutableStateOf("")
    private val visible = mutableStateOf(false)
    private val hideRunnable = Runnable { hide() }

    fun show(message: String) {
        text.value = message
        if (view == null) attach()
        visible.value = true
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, SHOW_MS)
    }

    private fun hide() {
        visible.value = false
        handler.postDelayed({ if (!visible.value) detach() }, 400)
    }

    fun dispose() {
        handler.removeCallbacksAndMessages(null)
        detach()
    }

    private fun attach() {
        val owner = OverlayLifecycleOwner().also { it.resume() }
        val compose = ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                AmbiSyncTheme {
                    val isVisible by visible
                    val message by text
                    AnimatedVisibility(
                        visible = isVisible,
                        enter = slideInHorizontally { it } + fadeIn(),
                        exit = slideOutHorizontally { it } + fadeOut(),
                    ) {
                        Row(
                            Modifier
                                .widthIn(max = 420.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(painterResource(R.drawable.ambisync_symbol), contentDescription = null, modifier = Modifier.size(34.dp, 32.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(message, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
        val density = service.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (32 * density).toInt()
            y = (32 * density).toInt()
        }
        windowManager.addView(compose, params)
        view = compose
        lifecycle = owner
    }

    private fun detach() {
        view?.let { runCatching { windowManager.removeView(it) } }
        lifecycle?.destroy()
        view = null
        lifecycle = null
    }

    companion object {
        private const val SHOW_MS = 3_500L

        /** Set while the key service is connected. */
        @Volatile var instance: NoticeOverlay? = null

        /** Shows [message] as AmbiSync notice, or as a plain toast if the key service is not active. */
        fun show(context: Context, message: String) {
            Handler(Looper.getMainLooper()).post {
                instance?.show(message) ?: Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
