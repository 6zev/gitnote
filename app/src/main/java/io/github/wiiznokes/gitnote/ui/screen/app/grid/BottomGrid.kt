package io.github.wiiznokes.gitnote.ui.screen.app.grid

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.ui.model.EditType
import io.github.wiiznokes.gitnote.ui.viewmodel.GridViewModel
import kotlin.math.roundToInt


@Composable
fun FloatingActionButtons(
    vm: GridViewModel,
    offset: FloatState,
    onEditClick: (Note, EditType) -> Unit,
    onDailyNoteClick: () -> Unit,
) {

    Column(
        modifier = Modifier
            .offset { IntOffset(x = 0, y = -offset.floatValue.roundToInt()) },
        horizontalAlignment = Alignment.End,
    ) {
        // today's daily note, created on first tap
        SmallFloatingActionButton(
            modifier = Modifier.padding(bottom = 12.dp, end = 4.dp),
            onClick = onDailyNoteClick,
        ) {
            Icon(
                imageVector = Icons.Default.CalendarMonth,
                contentDescription = stringResource(R.string.daily_note),
            )
        }

        FloatingActionButton(
            onClick = {
                onEditClick(vm.defaultNewNote(), EditType.Create)
            },
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "create note",
            )
        }
    }
}
