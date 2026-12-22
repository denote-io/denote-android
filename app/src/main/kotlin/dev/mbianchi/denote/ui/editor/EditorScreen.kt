package dev.mbianchi.denote.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.mikepenz.markdown.m3.Markdown
import dev.mbianchi.denote.R
import dev.mbianchi.denote.ui.LoadingBox
import dev.mbianchi.denote.ui.MessageEffect
import kotlinx.coroutines.delay

private const val SYNC_CHECK_MS = 2_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(viewModel: EditorViewModel, path: String, onOpenNote: (String) -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { viewModel.load() }
    // Leaving the screen or the app must not lose the last few keystrokes.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.flush() }
    DisposableEffect(Unit) { onDispose { viewModel.flush() } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.reloadIfSyncApplied()
                delay(SYNC_CHECK_MS)
            }
        }
    }
    MessageEffect(state.error, snackbar, viewModel::dismissError)

    // Taps on rendered links come to the view model; the system handler only opens allowed ones.
    val system = LocalUriHandler.current
    val links = remember(viewModel) {
        object : UriHandler {
            override fun openUri(uri: String) {
                viewModel.openLink(uri)
            }
        }
    }
    LaunchedEffect(state.openNote) {
        state.openNote?.let {
            viewModel.consumeLink()
            onOpenNote(it)
        }
    }
    LaunchedEffect(state.openExternal) {
        state.openExternal?.let { uri ->
            try {
                system.openUri(uri)
                viewModel.consumeLink()
            } catch (_: IllegalArgumentException) {
                // AndroidUriHandler's answer when no app takes the link.
                viewModel.cannotOpen(uri)
            }
        }
    }

    val field = rememberTextFieldState()
    var filledFrom by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    // Text loaded from disk replaces the field; typing flows back to the view model.
    LaunchedEffect(state.loads) {
        if (field.text.toString() != state.content) {
            field.edit {
                replace(0, length, state.content)
                placeCursorBeforeCharAt(0)
            }
        }
        filledFrom = state.loads
    }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() to filledFrom }
            .collect { (text, load) -> viewModel.edit(text, load) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            path.substringAfterLast('/'),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                state.conflict -> "Changed on another device"
                                state.saving -> "Saving…"
                                state.dirty -> "Edited"
                                else -> "Saved"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::togglePreview) {
                        if (state.preview) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit")
                        } else {
                            Icon(painterResource(R.drawable.ic_preview), contentDescription = "Preview")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val body = Modifier
            .fillMaxSize()
            .padding(padding)
            .consumeWindowInsets(padding)
            .imePadding()
        val margins = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        when {
            state.loading -> LoadingBox(Modifier.padding(padding))
            state.preview -> CompositionLocalProvider(LocalUriHandler provides links) {
                Markdown(
                    content = renderableMarkdown(state.content),
                    modifier = body.verticalScroll(rememberScrollState()).then(margins),
                )
            }
            else -> {
                // The field fills the screen, so a tap anywhere starts typing.
                BasicTextField(
                    state = field,
                    // A note that could not be read must not be overwritten.
                    readOnly = state.loads == 0,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    outputTransformation = rememberMarkdownStyling(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    modifier = body.focusRequester(focus).then(margins),
                )
                LaunchedEffect(Unit) { if (state.content.isEmpty()) focus.requestFocus() }
            }
        }
    }

    state.confirmLink?.let { uri -> ExternalLinkDialog(uri, viewModel::confirmLink, viewModel::cancelLink) }

    if (state.conflict) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("This note changed") },
            text = {
                Text(
                    "Sync brought a newer version of this note while you were editing. " +
                        "Keep your text or load the synced version.",
                )
            },
            confirmButton = { TextButton(onClick = viewModel::keepMine) { Text("Keep mine") } },
            dismissButton = { TextButton(onClick = viewModel::takeTheirs) { Text("Load synced") } },
        )
    }
}

/** Asks before a link leaves the app. Tapping outside or Cancel dismisses it. */
@Composable
private fun ExternalLinkDialog(uri: String, onOpen: (dontAskAgain: Boolean) -> Unit, onCancel: () -> Unit) {
    var dontAskAgain by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Open this link?") },
        text = {
            Column {
                Text("Are you sure? This leaves Denote and opens:")
                Text(
                    uri,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = dontAskAgain, role = Role.Checkbox) { dontAskAgain = it },
                ) {
                    Checkbox(checked = dontAskAgain, onCheckedChange = null)
                    Text("Don't ask again", modifier = Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onOpen(dontAskAgain) }) { Text("Open") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Styles headings, emphasis, code and links in the raw text, keeping every character editable. */
@Composable
private fun rememberMarkdownStyling(): OutputTransformation {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    return remember(colors, type) {
        val heading = listOf(type.headlineMedium, type.headlineSmall, type.titleLarge, type.titleMedium, type.titleSmall, type.titleSmall)
        val styles = MarkdownKind.entries.associateWith { kind ->
            when (kind) {
                MarkdownKind.Heading1, MarkdownKind.Heading2, MarkdownKind.Heading3,
                MarkdownKind.Heading4, MarkdownKind.Heading5, MarkdownKind.Heading6,
                -> SpanStyle(fontSize = heading[kind.ordinal].fontSize, fontWeight = FontWeight.Bold)
                MarkdownKind.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                MarkdownKind.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                MarkdownKind.Code -> SpanStyle(fontFamily = FontFamily.Monospace, background = colors.surfaceContainerHigh)
                MarkdownKind.Link -> SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline)
                MarkdownKind.Quote -> SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic)
                MarkdownKind.Syntax -> SpanStyle(color = colors.onSurfaceVariant.copy(alpha = 0.7f))
            }
        }
        OutputTransformation {
            markdownSpans(asCharSequence().toString()).forEach { addStyle(styles.getValue(it.kind), it.start, it.end) }
        }
    }
}
