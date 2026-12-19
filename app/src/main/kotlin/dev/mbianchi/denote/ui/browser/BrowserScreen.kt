package dev.mbianchi.denote.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mbianchi.denote.R
import dev.mbianchi.denote.bridge.Entry
import dev.mbianchi.denote.ui.ConfirmDialog
import dev.mbianchi.denote.ui.EmptyState
import dev.mbianchi.denote.ui.LoadingBox
import dev.mbianchi.denote.ui.MessageEffect
import dev.mbianchi.denote.ui.TextPromptDialog
import kotlinx.coroutines.delay

private enum class Prompt { NOTE, FOLDER, CAPTURE }

private const val SYNC_CHECK_MS = 2_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    vaultName: String,
    onOpenNote: (String) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var prompt by rememberSaveable { mutableStateOf<Prompt?>(null) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Entry?>(null) }
    var trashing by remember { mutableStateOf<Entry?>(null) }

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.reloadIfSyncApplied()
                delay(SYNC_CHECK_MS)
            }
        }
    }
    LaunchedEffect(state.created) {
        state.created?.let {
            viewModel.consumeCreated()
            onOpenNote(it)
        }
    }
    MessageEffect(state.error ?: state.notice, snackbar, viewModel::dismissMessages)
    BackHandler(enabled = state.folder.isNotEmpty() || state.query.isNotEmpty()) {
        if (state.query.isNotEmpty()) viewModel.setQuery("") else viewModel.up()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.folder.substringAfterLast('/').ifEmpty { vaultName },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (!viewModel.up()) onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { prompt = Prompt.CAPTURE }) {
                        Icon(
                            painterResource(R.drawable.ic_capture),
                            contentDescription = "Add to today's daily note",
                        )
                    }
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("New folder") },
                            leadingIcon = {
                                Icon(painterResource(R.drawable.ic_new_folder), contentDescription = null)
                            },
                            onClick = {
                                menu = false
                                prompt = Prompt.FOLDER
                            },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { prompt = Prompt.NOTE }) {
                Icon(Icons.Default.Add, contentDescription = "New note")
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                placeholder = { Text("Search this vault") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                state.loading -> LoadingBox()
                state.query.isNotBlank() -> SearchResults(state, onOpenNote)
                state.children.isEmpty() -> EmptyState(
                    title = "Nothing here yet",
                    hint = "Tap + to write a note.",
                )
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(state.children, key = { it.path }) { entry ->
                        EntryRow(
                            entry = entry,
                            onOpen = {
                                when {
                                    entry.isFolder -> viewModel.openFolder(entry.path)
                                    entry.isText -> onOpenNote(entry.path)
                                }
                            },
                            onRename = { renaming = entry },
                            onTrash = { trashing = entry },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    when (prompt) {
        Prompt.NOTE -> TextPromptDialog(
            title = "New note",
            label = "Name",
            confirm = "Create",
            onConfirm = {
                prompt = null
                viewModel.createNote(it)
            },
            onDismiss = { prompt = null },
        )
        Prompt.FOLDER -> TextPromptDialog(
            title = "New folder",
            label = "Name",
            confirm = "Create",
            onConfirm = {
                prompt = null
                viewModel.createFolder(it)
            },
            onDismiss = { prompt = null },
        )
        Prompt.CAPTURE -> TextPromptDialog(
            title = "Add to today's daily note",
            label = "Text",
            confirm = "Add",
            singleLine = false,
            onConfirm = {
                prompt = null
                viewModel.capture(it)
            },
            onDismiss = { prompt = null },
        )
        null -> Unit
    }
    renaming?.let { entry ->
        TextPromptDialog(
            title = "Rename",
            label = "Name",
            confirm = "Rename",
            initial = entry.name,
            onConfirm = {
                renaming = null
                viewModel.rename(entry, it)
            },
            onDismiss = { renaming = null },
        )
    }
    trashing?.let { entry ->
        ConfirmDialog(
            title = "Move to trash?",
            text = "${entry.name} moves to this vault's trash. Restore it from Denote on your computer.",
            confirm = "Move to trash",
            onConfirm = {
                trashing = null
                viewModel.trash(entry)
            },
            onDismiss = { trashing = null },
        )
    }
}

@Composable
private fun EntryRow(entry: Entry, onOpen: () -> Unit, onRename: () -> Unit, onTrash: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val openable = entry.isFolder || entry.isText
    ListItem(
        supportingContent = if (openable) null else ({ Text("Not editable on Android yet") }),
        leadingContent = {
            Icon(
                painterResource(if (entry.isFolder) R.drawable.ic_folder else R.drawable.ic_note),
                contentDescription = if (entry.isFolder) "Folder" else "File",
                tint = if (entry.isFolder) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Actions for ${entry.name}")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = {
                            menu = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Move to trash") },
                        onClick = {
                            menu = false
                            onTrash()
                        },
                    )
                }
            }
        },
        modifier = Modifier.clickable(enabled = openable, onClick = onOpen),
    ) { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun SearchResults(state: BrowserState, onOpenNote: (String) -> Unit) {
    if (state.hits.isEmpty() && !state.searching) {
        EmptyState(title = "No matches", hint = "Try another word.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(state.hits) { hit ->
            ListItem(
                supportingContent = {
                    Text(if (hit.line > 0) "${hit.path} · line ${hit.line}" else hit.path)
                },
                modifier = Modifier.clickable { onOpenNote(hit.path) },
            ) {
                Text(hit.snippet, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider()
        }
    }
}
