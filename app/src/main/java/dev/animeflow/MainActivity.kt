package dev.animeflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import dev.animeflow.ui.AnimeFlowApp
import dev.animeflow.ui.AnimeFlowTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AnimeFlowTheme {
                Surface(modifier = Modifier.fillMaxSize()) { AnimeFlowApp() }
            }
        }
    }
}
