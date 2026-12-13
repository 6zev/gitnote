package io.github.wiiznokes.gitnote.ui.screen.app.edit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.manager.textStats
import io.github.wiiznokes.gitnote.ui.viewmodel.edit.TextVM
import io.github.wiiznokes.gitnote.utils.getParentPath

val bottomBarHeight = 50.dp


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefaultRow(
    vm: TextVM,
    modifier: Modifier = Modifier,
    isReadOnlyModeActive: Boolean,
    onOpenHistory: (String) -> Unit,
    leftContent: @Composable () -> Unit = {},
    onAttachClick: (() -> Unit)? = null,
    onPasteImageClick: (() -> Unit)? = null,
    onFindClick: (() -> Unit)? = null,
    onOutlineClick: (() -> Unit)? = null,
) {

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(bottomBarHeight),
    ) {

        Row(
            modifier = Modifier
                .align(Alignment.BottomStart),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leftContent()
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter),
            verticalAlignment = Alignment.CenterVertically
        ) {

            val history = vm.historyManager.collectAsState().value

            SmallButton(
                onClick = { vm.undo() },
                enabled = !isReadOnlyModeActive && history.index > 0,
                imageVector = Icons.AutoMirrored.Filled.Undo,
                contentDescription = "undo"
            )
            SmallButton(
                onClick = { vm.redo() },
                enabled = !isReadOnlyModeActive && history.size - 1 > history.index,
                imageVector = Icons.AutoMirrored.Filled.Redo,
                contentDescription = "redo"
            )
        }

        val bottomSheetExpanded = rememberSaveable { mutableStateOf(false) }

        if (bottomSheetExpanded.value) {
            ModalBottomSheet(onDismissRequest = { bottomSheetExpanded.value = false }) {
                Text(
                    modifier = Modifier
                        .padding(10.dp),
                    text = stringResource(R.string.extension, vm.previousNote.fileExtension().text)
                )
                Text(
                    modifier = Modifier
                        .padding(10.dp),
                    text = stringResource(
                        R.string.parent_path,
                        getParentPath(vm.previousNote.relativePath)
                    )
                )
                TextButton(
                    modifier = Modifier.padding(10.dp),
                    onClick = {
                        bottomSheetExpanded.value = false
                        onOpenHistory(vm.previousNote.relativePath)
                    }
                ) {
                    Text(text = stringResource(R.string.note_history))
                }
                if (onFindClick != null) {
                    TextButton(
                        modifier = Modifier.padding(10.dp),
                        onClick = {
                            bottomSheetExpanded.value = false
                            onFindClick()
                        }
                    ) {
                        Text(text = stringResource(R.string.find_replace))
                    }
                }
                if (onOutlineClick != null) {
                    TextButton(
                        modifier = Modifier.padding(10.dp),
                        onClick = {
                            bottomSheetExpanded.value = false
                            onOutlineClick()
                        }
                    ) {
                        Text(text = stringResource(R.string.outline))
                    }
                }
                // word/char/line count, computed only while the sheet is
                // open so typing never pays for the scan
                val stats = remember(vm.content.value.text) {
                    textStats(vm.content.value.text)
                }
                Text(
                    modifier = Modifier.padding(10.dp),
                    text = stringResource(
                        R.string.text_stats,
                        stats.words, stats.chars, stats.lines, stats.readingMinutes,
                    )
                )
                // locked: keep the actions visible but disabled, so the
                // bar does not change shape when the note is locked
                if (onAttachClick != null) {
                    TextButton(
                        enabled = !isReadOnlyModeActive,
                        modifier = Modifier.padding(10.dp),
                        onClick = {
                            bottomSheetExpanded.value = false
                            onAttachClick()
                        }
                    ) {
                        Text(text = stringResource(R.string.attach_file))
                    }
                }
                if (onPasteImageClick != null) {
                    TextButton(
                        enabled = !isReadOnlyModeActive,
                        modifier = Modifier.padding(10.dp),
                        onClick = {
                            bottomSheetExpanded.value = false
                            onPasteImageClick()
                        }
                    ) {
                        Text(text = stringResource(R.string.paste_image))
                    }
                }

            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallButton(
                onClick = { bottomSheetExpanded.value = true },
                imageVector = Icons.Default.MoreVert,
                contentDescription = "more actions"
            )
        }
    }
}


@Composable
fun SmallSeparator(
) {
    VerticalDivider(
        modifier = Modifier.padding(horizontal = 5.dp),
        color = Color.Gray,
        thickness = 1.dp,
    )
}

@Composable
fun SmallButton(
    onClick: () -> Unit,
    imageVector: ImageVector,
    enabled: Boolean = true,
    contentDescription: String?,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(36.dp)
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp)
        )
    }
}