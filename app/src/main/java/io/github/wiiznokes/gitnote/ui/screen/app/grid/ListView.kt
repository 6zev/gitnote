package io.github.wiiznokes.gitnote.ui.screen.app.grid

import android.view.MotionEvent

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import androidx.compose.foundation.layout.size
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.ui.component.AttachmentThumbnail
import io.github.wiiznokes.gitnote.ui.model.GridNote
import java.text.DateFormat
import java.util.Date

@Composable
internal fun NoteListView(
    gridNotes: LazyPagingItems<GridNote>,
    selectedTag: String?,
    onClearTag: () -> Unit,
    repoPath: String,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    selectionActive: Boolean,
    currentNoteFolderRelativePath: String,
    onNoteClick: (GridNote) -> Unit,
    onDeleteNote: (Note) -> Unit,
    onSelectNote: (Note) -> Unit,
    onOpenHistory: (String) -> Unit,
    selectedPaths: Set<String>,
    pinnedPaths: Set<String>,
    onTogglePin: (Note) -> Unit,
    onMoveNote: (Note) -> Unit,
) {

    LazyColumn(
        modifier = modifier,
        state = listState
    ) {
        item {
            Spacer(modifier = Modifier.height(topSpacerHeight))
        }

        if (selectedTag != null) {
            item(key = "tag-filter") {
                TagFilterChip(selectedTag, onClearTag)
            }
        }

        items(
            count = gridNotes.itemCount,
            key = gridNotes.itemKey { it.note.relativePath },
            contentType = { "note" }
        ) { index ->
            val gridNote = gridNotes[index] ?: return@items

            // plain params, see NoteCard: Note.equals is id-only
            val title = remember(
                gridNote.note.relativePath,
                currentNoteFolderRelativePath,
            ) {
                if (currentNoteFolderRelativePath.isEmpty()) {
                    gridNote.note.relativePath
                } else {
                    gridNote.note.relativePath.substring(currentNoteFolderRelativePath.length + 1)
                }
            }
            val formattedDate = remember(gridNote.note.lastModifiedTimeMillis) {
                listDateFormat.format(Date(gridNote.note.lastModifiedTimeMillis))
            }

            NoteListRow(
                gridNote = gridNote,
                title = title,
                formattedDate = formattedDate,
                repoPath = repoPath,
                firstImagePath = gridNote.note.firstImagePath,
                selectionActive = selectionActive,
                onNoteClick = onNoteClick,
                onDeleteNote = onDeleteNote,
                onSelectNote = onSelectNote,
                onOpenHistory = onOpenHistory,
                selected = gridNote.note.relativePath in selectedPaths,
                pinned = gridNote.note.relativePath in pinnedPaths,
                onTogglePin = onTogglePin,
                onMoveNote = onMoveNote,
            )
        }

        item {
            Spacer(modifier = Modifier.height(topBarHeight + 10.dp))
        }
    }
}

@Composable
private fun NoteListRow(
    gridNote: GridNote,
    title: String,
    formattedDate: String,
    repoPath: String,
    firstImagePath: String,
    selectionActive: Boolean,
    onNoteClick: (GridNote) -> Unit,
    onDeleteNote: (Note) -> Unit,
    onSelectNote: (Note) -> Unit,
    onOpenHistory: (String) -> Unit,
    selected: Boolean,
    pinned: Boolean,
    onTogglePin: (Note) -> Unit,
    onMoveNote: (Note) -> Unit,
) {
    val dropDownExpanded = remember { mutableStateOf(false) }
    val clickPosition = remember { mutableStateOf(Offset.Zero) }

    val rowBackground =
        if (selected) MaterialTheme.colorScheme.surfaceColorAtElevation(6.dp)
        else MaterialTheme.colorScheme.surface

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground)
            .combinedClickable(
                onLongClick = { dropDownExpanded.value = true },
                onClick = { onNoteClick(gridNote) }
            )
            .pointerInteropFilter {
                // see NoteCard: only record the initial touch, not every
                // move event while scrolling
                if (it.action == MotionEvent.ACTION_DOWN) {
                    clickPosition.value = Offset(it.x, it.y)
                }
                false
            }
    ) {
        Box {
            NoteActionsDropdown(
                gridNote = gridNote,
                selectionActive = selectionActive,
                onDeleteNote = onDeleteNote,
                onSelectNote = onSelectNote,
                onOpenHistory = onOpenHistory,
                pinned = pinned,
                onTogglePin = onTogglePin,
                onMoveNote = onMoveNote,
                dropDownExpanded = dropDownExpanded,
                clickPosition = clickPosition
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (firstImagePath.isNotEmpty()) {
                    AttachmentThumbnail(
                        repoPath = repoPath,
                        relativePath = firstImagePath,
                        lastModifiedTimeMillis = gridNote.note.lastModifiedTimeMillis,
                        modifier = Modifier.size(48.dp),
                        maxDimensionPx = 192,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                Column(
                    verticalArrangement = Arrangement.Center
                ) {

                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = formattedDate,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (pinned) {
                    Spacer(modifier = Modifier.weight(1f))
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        HorizontalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.surfaceColorAtElevation(80.dp)
        )
    }
}
private val listDateFormat: DateFormat =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
