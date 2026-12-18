package dev.mbianchi.denote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.mbianchi.denote.ui.DenoteApp
import dev.mbianchi.denote.ui.theme.DenoteTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as DenoteApplication).container
        setContent {
            DenoteTheme { DenoteApp(container) }
        }
    }
}
