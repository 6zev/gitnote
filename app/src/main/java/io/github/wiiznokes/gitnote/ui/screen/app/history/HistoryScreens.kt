package io.github.wiiznokes.gitnote.ui.screen.app.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.manager.SyncState
import io.github.wiiznokes.gitnote.ui.component.AppPage
import io.github.wiiznokes.gitnote.ui.component.RequestConfirmationDialog
import io.github.wiiznokes.gitnote.ui.model.ConflictSide
import io.github.wiiznokes.gitnote.ui.model.DeletedNoteEntry
import io.github.wiiznokes.gitnote.ui.model.DiffLineType
import io.github.wiiznokes.gitnote.ui.model.NoteHistoryEntry
import io.github.wiiznokes.gitnote.ui.model.lineDiff
import io.github.wiiznokes.gitnote.ui.viewmodel.HistoryViewModel
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private fun formatTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        .format(Date(millis))

@Composable
private fun DiffView(old: String, new: String) {
    val diff = remember(old, new) { lineDiff(old, new) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 400.dp)
            .verticalScroll(rememberScrollState())
    ) {
        diff.forEach { line ->
            val (prefix, background) = when (line.type) {
                DiffLineType.Added -> "+" to Color(0xFF1B5E20).copy(alpha = 0.25f)
                DiffLineType.Removed -> "-" to Color(0xFFB71C1C).copy(alpha = 0.25f)
                DiffLineType.Context -> " " to Color.Transparent
            }
            Text(
                text = "$prefix ${line.text}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(background)
                    .padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun ContentView(content: String?) {
    Text(
        text = content ?: stringResource(R.string.file_deleted_on_this_side),
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 400.dp)
            .verticalScroll(rememberScrollState())
            .padding(4.dp),
    )
}

/* ------------------------------------------------------------------ */
/*  note history                                                       */
/* ------------------------------------------------------------------ */

@Composable
fun NoteHistoryScreen(
    path: String,
    onBackClick: () -> Unit,
    onRestored: () -> Unit,
) {
    val vm: HistoryViewModel = viewModel()
    val history by vm.history.collectAsState()

    LaunchedEffect(path) { vm.loadHistory(path) }

    AppPage(
        title = stringResource(R.string.note_history),
        onBackClick = onBackClick,
    ) {
        Text(
            text = path,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 8.dp),
        )

        when (val entries = history) {
            null -> CircularProgressIndicator()
            else -> if (entries.isEmpty()) {
                Text(stringResource(R.string.no_history))
            } else {
                entries.forEach { entry ->
                    HistoryEntryCard(
                        path = path,
                        entry = entry,
                        vm = vm,
                        onRestored = onRestored,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryEntryCard(
    path: String,
    entry: NoteHistoryEntry,
    vm: HistoryViewModel,
    onRestored: () -> Unit,
) {
    var expanded by remember(entry.oid) { mutableStateOf(false) }
    var content by remember(entry.oid) { mutableStateOf<String?>(null) }
    var current by remember(entry.oid) { mutableStateOf<String?>(null) }
    var showDiff by remember(entry.oid) { mutableStateOf(true) }
    val confirmRestore = remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable {
                expanded = !expanded
                if (expanded && content == null) {
                    scope.launch {
                        content = vm.contentAt(entry.oid, entry.path)
                        current = vm.currentContent(path)
                    }
                }
            }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = entry.message.ifEmpty { entry.shortOid },
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = "${formatTime(entry.timeMillis)} · ${entry.authorName} · ${entry.shortOid}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entry.path != path) {
                Text(
                    text = entry.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (expanded) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    OutlinedButton(onClick = { showDiff = true }) {
                        Text(stringResource(R.string.diff_with_current))
                    }
                    OutlinedButton(onClick = { showDiff = false }) {
                        Text(stringResource(R.string.view_content))
                    }
                    Button(onClick = { confirmRestore.value = true }) {
                        Text(stringResource(R.string.restore_this_version))
                    }
                }

                val old = content
                if (old == null) {
                    CircularProgressIndicator()
                } else if (showDiff) {
                    DiffView(old = old, new = current ?: "")
                } else {
                    ContentView(old)
                }
            }
        }
    }

    RequestConfirmationDialog(
        expanded = confirmRestore,
        text = stringResource(R.string.restore_version_confirmation),
        onConfirmation = { vm.restoreVersion(path, entry, onRestored) },
    )
}

/* ------------------------------------------------------------------ */
/*  deleted notes                                                      */
/* ------------------------------------------------------------------ */

@Composable
fun DeletedNotesScreen(
    onBackClick: () -> Unit,
    onRestored: () -> Unit,
) {
    val vm: HistoryViewModel = viewModel()
    val deleted by vm.deleted.collectAsState()

    LaunchedEffect(Unit) { vm.loadDeleted() }

    AppPage(
        title = stringResource(R.string.deleted_notes),
        onBackClick = onBackClick,
    ) {
        when (val entries = deleted) {
            null -> CircularProgressIndicator()
            else -> if (entries.isEmpty()) {
                Text(stringResource(R.string.no_deleted_notes))
            } else {
                entries.forEach { entry ->
                    DeletedEntryCard(entry = entry, vm = vm, onRestored = onRestored)
                }
            }
        }
    }
}

@Composable
private fun DeletedEntryCard(
    entry: DeletedNoteEntry,
    vm: HistoryViewModel,
    onRestored: () -> Unit,
) {
    var expanded by remember(entry.path, entry.deletionOid) { mutableStateOf(false) }
    var content by remember(entry.path, entry.deletionOid) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable {
                expanded = !expanded
                if (expanded && content == null) {
                    scope.launch {
                        content = vm.contentAt(entry.parentOid, entry.path)
                    }
                }
            }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = entry.path, style = MaterialTheme.typography.titleSmall)
            Text(
                text = "${formatTime(entry.timeMillis)} · ${entry.authorName} · ${entry.message}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (expanded) {
                if (content == null) {
                    CircularProgressIndicator()
                } else {
                    ContentView(content)
                }
                Button(
                    onClick = { vm.restoreDeleted(entry, onRestored) },
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text(stringResource(R.string.restore_deleted_note))
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/*  merge conflicts                                                    */
/* ------------------------------------------------------------------ */

@Composable
fun ConflictScreen(
    onBackClick: () -> Unit,
    onFinished: () -> Unit,
) {
    val vm: HistoryViewModel = viewModel()
    val syncState by vm.syncState.collectAsState()
    val confirmAbort = remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refreshConflicts() }

    val paths = (syncState as? SyncState.Conflict)?.paths ?: emptyList()
    val inConflict = syncState is SyncState.Conflict

    AppPage(
        title = stringResource(R.string.merge_conflicts),
        onBackClick = onBackClick,
    ) {
        if (!inConflict) {
            Text(stringResource(R.string.no_merge_conflict))
        } else if (paths.isEmpty()) {
            Text(stringResource(R.string.all_conflicts_resolved))
        } else {
            Text(
                text = stringResource(R.string.merge_conflict_explanation),
                modifier = Modifier.padding(bottom = 8.dp),
            )
            paths.forEach { path ->
                ConflictCard(path = path, vm = vm)
            }
        }

        if (inConflict) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 16.dp),
            ) {
                Button(
                    onClick = { vm.completeMerge(onFinished) },
                    enabled = paths.isEmpty(),
                ) {
                    Text(stringResource(R.string.complete_merge))
                }
                OutlinedButton(onClick = { confirmAbort.value = true }) {
                    Text(stringResource(R.string.abort_merge))
                }
            }
        }
    }

    RequestConfirmationDialog(
        expanded = confirmAbort,
        text = stringResource(R.string.abort_merge_confirmation),
        onConfirmation = { vm.abortMerge(onFinished) },
    )
}

private enum class ConflictView { Ours, Theirs, Base, Diff, Edit }

@Composable
private fun ConflictCard(path: String, vm: HistoryViewModel) {
    var expanded by remember(path) { mutableStateOf(false) }
    var ours by remember(path) { mutableStateOf<String?>(null) }
    var theirs by remember(path) { mutableStateOf<String?>(null) }
    var base by remember(path) { mutableStateOf<String?>(null) }
    var loaded by remember(path) { mutableStateOf(false) }
    var view by remember(path) { mutableStateOf(ConflictView.Diff) }
    var edited by remember(path) { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable {
                expanded = !expanded
                if (expanded && !loaded) {
                    scope.launch {
                        ours = vm.conflictSide(path, ConflictSide.Ours)
                        theirs = vm.conflictSide(path, ConflictSide.Theirs)
                        base = vm.conflictSide(path, ConflictSide.Ancestor)
                        edited = ours ?: theirs ?: ""
                        loaded = true
                    }
                }
            }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = path, style = MaterialTheme.typography.titleSmall)

            if (expanded) {
                if (!loaded) {
                    CircularProgressIndicator()
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    ) {
                        OutlinedButton(onClick = { view = ConflictView.Ours }) {
                            Text(stringResource(R.string.conflict_mine))
                        }
                        OutlinedButton(onClick = { view = ConflictView.Theirs }) {
                            Text(stringResource(R.string.conflict_remote))
                        }
                        OutlinedButton(onClick = { view = ConflictView.Diff }) {
                            Text(stringResource(R.string.diff))
                        }
                        OutlinedButton(onClick = { view = ConflictView.Edit }) {
                            Text(stringResource(R.string.edit_result))
                        }
                    }

                    when (view) {
                        ConflictView.Ours -> ContentView(ours)
                        ConflictView.Theirs -> ContentView(theirs)
                        ConflictView.Base -> ContentView(base)
                        ConflictView.Diff -> DiffView(old = ours ?: "", new = theirs ?: "")
                        ConflictView.Edit -> OutlinedTextField(
                            value = edited,
                            onValueChange = { edited = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 200.dp, max = 400.dp),
                        )
                    }

                    if (base != null) {
                        OutlinedButton(
                            onClick = { view = ConflictView.Base },
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text(stringResource(R.string.conflict_base))
                        }
                    }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Button(onClick = { vm.resolve(path, ours) }) {
                            Text(stringResource(R.string.keep_mine))
                        }
                        Button(onClick = { vm.resolve(path, theirs) }) {
                            Text(stringResource(R.string.keep_remote))
                        }
                        Button(onClick = { vm.resolveKeepBoth(path) }) {
                            Text(stringResource(R.string.keep_both))
                        }
                        if (view == ConflictView.Edit) {
                            Button(onClick = { vm.resolve(path, edited) }) {
                                Text(stringResource(R.string.save_edited_result))
                            }
                        }
                    }
                }
            }
        }
    }
}
