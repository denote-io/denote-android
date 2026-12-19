package dev.mbianchi.denote.ui.sync

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

private const val TAG = "DenoteScan"
private const val HINT = "Point the camera at the QR code in the Sync panel of Denote on your computer."

/** Enough detail for the code on a screen at arm's length. */
private val ANALYSIS_SIZE = Size(1280, 720)

/** Shows the camera until it reads a pairing code. Needs the camera permission. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanDialog(onCode: (String) -> Unit, onClose: () -> Unit) {
    var hint by remember { mutableStateOf(HINT) }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Scan QR code") },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Filled.Close, contentDescription = "Close")
                        }
                    },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Camera(
                        onText = {
                            if (isPairingCode(it)) onCode(it) else hint = "That is not a Denote pairing code. $HINT"
                        },
                        onUnavailable = {
                            hint = "The camera is not available. Close this and enter the code instead."
                        },
                    )
                }
                Text(
                    hint,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(24.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

@Composable
private fun Camera(onText: (String) -> Unit, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val currentOnText by rememberUpdatedState(onText)
    val currentOnUnavailable by rememberUpdatedState(onUnavailable)
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }

    LaunchedEffect(context, lifecycle) {
        try {
            scan(context, lifecycle, onSurface = { surface = it }, onText = { currentOnText(it) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Unable to open the camera", error)
            currentOnUnavailable()
        }
    }
    surface?.let {
        CameraXViewfinder(
            surfaceRequest = it,
            modifier = Modifier.fillMaxSize().semantics { contentDescription = "Camera preview" },
        )
    }
}

/** Runs the camera until cancelled. Reports every text it reads once in a row, on the main thread. */
private suspend fun scan(
    context: Context,
    lifecycle: LifecycleOwner,
    onSurface: (SurfaceRequest) -> Unit,
    onText: (String) -> Unit,
) {
    val provider = ProcessCameraProvider.awaitInstance(context)
    val selector = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA)
        .firstOrNull(provider::hasCamera)
        ?: error("This device has no camera")
    val preview = Preview.Builder().build().apply { setSurfaceProvider(onSurface) }
    val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                )
                .build(),
        )
        .build()
    val worker = Executors.newSingleThreadExecutor()
    val decoder = QrDecoder()
    var last: String? = null
    analysis.setAnalyzer(worker) { frame ->
        val text = frame.use(decoder::read)
        if (text != null && text != last) {
            last = text
            context.mainExecutor.execute { onText(text) }
        }
    }
    try {
        provider.bindToLifecycle(lifecycle, selector, preview, analysis)
        awaitCancellation()
    } finally {
        provider.unbind(preview, analysis)
        worker.shutdown()
    }
}

private fun QrDecoder.read(frame: ImageProxy): String? {
    val plane = frame.planes[0]
    val luminance = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
    return decode(luminance, plane.rowStride, frame.width, frame.height)
}
