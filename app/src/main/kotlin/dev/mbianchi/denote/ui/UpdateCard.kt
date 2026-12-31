package dev.mbianchi.denote.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.mbianchi.denote.update.UpdateState

/** Offers a new version. Nothing is shown while the app is up to date. */
@Composable
fun UpdateCard(state: UpdateState, isAllowed: () -> Boolean, onInstall: () -> Unit, modifier: Modifier = Modifier) {
    val release = state.available ?: return
    val context = LocalContext.current
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (isAllowed()) onInstall()
    }
    Card(modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Denote ${release.version} is available", style = MaterialTheme.typography.titleMedium)
            if (state.installing) {
                Text(if (state.downloaded) "Denote closes when it installs." else "Downloading the update. Denote closes when it installs.", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@Column
            }
            Text(
                if (isAllowed()) {
                    "Your vaults stay on this phone."
                } else {
                    "Allow Denote to install apps once, and later updates install by themselves."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                onClick = {
                    if (isAllowed()) {
                        onInstall()
                    } else {
                        settings.launch(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
                        )
                    }
                },
            ) { Text("Update") }
        }
    }
}
