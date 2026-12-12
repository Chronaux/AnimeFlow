package dev.animeflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import dev.animeflow.ui.AnimeFlowApp
import dev.animeflow.ui.AnimeFlowTheme

class MainActivity : ComponentActivity() {
    private var detach: (() -> Unit)? = null
    override fun onStart() {
        super.onStart()
        if (!BuildConfig.DEBUG) return
        detach = dev.animeflow.diagnostics.DebugStats.attach(window)
        val start = if (cold) android.os.Process.getStartElapsedRealtime() else android.os.SystemClock.elapsedRealtime()
        val label = if (cold) "cold_start" else "warm_start"
        cold = false
        window.decorView.postOnAnimation {
            android.util.Log.d("AnimeFlowTiming", "$label=${android.os.SystemClock.elapsedRealtime() - start}ms")
        }
    }
    override fun onStop() {
        detach?.invoke()
        detach = null
        super.onStop()
    }
    private companion object { var cold = true }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_AnimeFlow)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(getColor(R.color.launcher_bg)))
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent {
            AnimeFlowTheme {
                Surface(modifier = Modifier.fillMaxSize()) { AnimeFlowApp() }
            }
        }
    }
}
