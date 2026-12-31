package dev.mbianchi.denote

import android.content.Intent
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
        if (savedInstanceState == null) handle(intent)
        setContent {
            DenoteTheme { DenoteApp(container) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.action == INSTALL_UPDATE) (application as DenoteApplication).container.installUpdate()
    }

    companion object {
        const val INSTALL_UPDATE = "dev.mbianchi.denote.INSTALL_UPDATE"
    }
}
