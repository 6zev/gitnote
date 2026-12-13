package io.github.wiiznokes.gitnote.ui.screen.app

import android.util.Log
import androidx.compose.animation.ContentTransform
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import dev.olshevski.navigation.reimagined.AnimatedNavHost
import dev.olshevski.navigation.reimagined.NavAction
import dev.olshevski.navigation.reimagined.NavBackHandler
import dev.olshevski.navigation.reimagined.NavTransitionScope
import dev.olshevski.navigation.reimagined.NavTransitionSpec
import dev.olshevski.navigation.reimagined.navigate
import dev.olshevski.navigation.reimagined.popUpTo
import dev.olshevski.navigation.reimagined.pop
import dev.olshevski.navigation.reimagined.rememberNavController
import io.github.wiiznokes.gitnote.ExternalAction
import io.github.wiiznokes.gitnote.ExternalActionRequest
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.data.room.Note
import io.github.wiiznokes.gitnote.helper.NoteSaver
import io.github.wiiznokes.gitnote.manager.MergeConflictPendingException
import io.github.wiiznokes.gitnote.ui.model.EditType
import io.github.wiiznokes.gitnote.ui.destination.AppDestination
import io.github.wiiznokes.gitnote.ui.destination.EditParams
import io.github.wiiznokes.gitnote.ui.destination.SettingsDestination
import io.github.wiiznokes.gitnote.ui.screen.app.edit.EditScreen
import io.github.wiiznokes.gitnote.ui.screen.app.grid.GridScreen
import io.github.wiiznokes.gitnote.ui.screen.app.history.ConflictScreen
import io.github.wiiznokes.gitnote.ui.screen.app.history.DeletedNotesScreen
import io.github.wiiznokes.gitnote.ui.screen.app.history.NoteHistoryScreen
import io.github.wiiznokes.gitnote.ui.screen.settings.SettingsNav
import io.github.wiiznokes.gitnote.ui.utils.crossFade
import io.github.wiiznokes.gitnote.ui.utils.slide
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private const val TAG = "AppScreen"

@Composable
fun AppScreen(
    appDestination: AppDestination,
    externalActionRequest: ExternalActionRequest? = null,
    onExternalActionConsumed: (Long) -> Unit = {},
    onCloseRepo: () -> Unit,
) {

    val initialBackstack: List<AppDestination> = rememberSaveable {
        buildList {
            add(appDestination)

            if (NoteSaver.isEditUnsaved()) {
                val saveInfo = NoteSaver.getSaveState()
                if (saveInfo == null) {
                    Log.d(TAG, "can't retrieve the last saved note state")
                } else {
                    Log.d(TAG, "launch as EDIT_IS_UNSAVED")
                    add(
                        AppDestination.Edit(
                            EditParams.Saved(
                                note = saveInfo.previousNote,
                                editType = saveInfo.editType,
                                name = saveInfo.name,
                                content = saveInfo.content
                            )
                        )
                    )
                }
            }
        }
    }


    val navController =
        rememberNavController(initialBackstack)

    NavBackHandler(navController)

    val scope = rememberCoroutineScope()
    val storageManager = MyApp.appModule.storageManager
    val uiHelper = MyApp.appModule.uiHelper

    fun openNote(note: Note) {
        navController.navigate(
            AppDestination.Edit(EditParams.Idle(note, EditType.Update))
        )
    }

    fun toast(resId: Int, vararg args: Any?) {
        uiHelper.makeToast(uiHelper.getString(resId, *args))
    }

    /** Shared result handling for share / daily / pending captures. */
    fun handleCaptureResult(result: Result<Note>, toastSaved: Boolean) {
        result.onSuccess { note ->
            if (toastSaved) toast(R.string.share_saved, note.relativePath)
            openNote(note)
        }.onFailure { err ->
            if (err is MergeConflictPendingException) {
                toast(R.string.capture_pending_conflict)
                navController.navigate(AppDestination.Conflicts)
            } else {
                toast(R.string.capture_failed, err.message ?: "")
            }
        }
    }

    // tag tapped in a note preview: applied to the grid when we land there
    var pendingTagFilter by remember { mutableStateOf<String?>(null) }

    var dailyOpening by remember { mutableStateOf(false) }
    fun openDailyNote() {
        // double tap: one editor, one daily note
        if (dailyOpening) return
        dailyOpening = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    storageManager.openOrCreateDailyNote(LocalDate.now())
                }
                handleCaptureResult(result, toastSaved = false)
            } finally {
                dailyOpening = false
            }
        }
    }

    fun processPendingCaptures() {
        scope.launch {
            val (result, stillBlocked) = withContext(Dispatchers.IO) {
                val processed = storageManager.processPendingCaptures()
                val blocked = processed.getOrNull() == null &&
                    storageManager.pendingCaptures().isNotEmpty() &&
                    storageManager.isMergeInProgress()
                processed to blocked
            }
            result.onSuccess { note ->
                when {
                    note != null -> {
                        toast(R.string.share_saved, note.relativePath)
                        openNote(note)
                    }
                    stillBlocked -> {
                        toast(R.string.capture_pending_conflict)
                        navController.navigate(AppDestination.Conflicts)
                    }
                    // empty queue (e.g. right after a normal setup): nothing
                    else -> Unit
                }
            }.onFailure { err ->
                toast(R.string.capture_failed, err.message ?: "")
            }
        }
    }

    // Widget / shortcut / share actions, handed over by MainActivity once
    // the app is unlocked and a repository is open.
    LaunchedEffect(externalActionRequest?.id) {
        val request = externalActionRequest ?: return@LaunchedEffect
        try {
            when (val action = request.action) {
                ExternalAction.NewNote -> {
                    val (conflict, draft) = withContext(Dispatchers.IO) {
                        storageManager.isMergeInProgress() to
                            storageManager.newNoteDraft()
                    }
                    if (conflict) {
                        toast(R.string.capture_pending_conflict)
                        navController.navigate(AppDestination.Conflicts)
                    } else {
                        navController.navigate(
                            AppDestination.Edit(
                                EditParams.Idle(draft, EditType.Create)
                            )
                        )
                    }
                }

                is ExternalAction.DailyNote -> {
                    val result = withContext(Dispatchers.IO) {
                        storageManager.openOrCreateDailyNote(action.date)
                    }
                    handleCaptureResult(result, toastSaved = false)
                }

                is ExternalAction.Share -> {
                    val result = withContext(Dispatchers.IO) {
                        storageManager.createSharedNote(action.subject, action.text)
                    }
                    handleCaptureResult(result, toastSaved = true)
                }

                is ExternalAction.OpenNote -> {
                    val note = withContext(Dispatchers.IO) {
                        storageManager.getNote(action.relativePath)
                    }
                    if (note == null) {
                        toast(R.string.note_not_found)
                    } else {
                        openNote(note)
                    }
                }

                // shared files are copied + queued by MainActivity before
                // they reach navigation; replaying the queue handles them
                is ExternalAction.ShareFiles -> processPendingCaptures()
                ExternalAction.ProcessPending -> processPendingCaptures()
                ExternalAction.UnsupportedShare -> toast(R.string.share_unsupported)
            }
        } finally {
            onExternalActionConsumed(request.id)
        }
    }

    AnimatedNavHost(
        controller = navController,
        transitionSpec = AppNavTransitionSpec
    ) {
        when (it) {

            is AppDestination.Grid -> {
                GridScreen(
                    tagFilterRequest = pendingTagFilter,
                    onTagFilterConsumed = { pendingTagFilter = null },
                    onSettingsClick = {
                        navController.navigate(
                            AppDestination.Settings(
                                SettingsDestination.Main
                            )
                        )
                    },
                    onEditClick = { note, editType ->
                        navController.navigate(AppDestination.Edit(EditParams.Idle(note, editType)))
                    },
                    onOpenHistory = { path ->
                        navController.navigate(AppDestination.History(path))
                    },
                    onOpenDeletedNotes = {
                        navController.navigate(AppDestination.DeletedNotes)
                    },
                    onOpenConflicts = {
                        navController.navigate(AppDestination.Conflicts)
                    },
                    onDailyNoteClick = { openDailyNote() },
                )
            }

            is AppDestination.Edit -> EditScreen(
                editParams = it.params,
                onFinished = {
                    navController.pop()
                },
                onOpenHistory = { path ->
                    navController.navigate(AppDestination.History(path))
                },
                onOpenNote = { note -> openNote(note) },
                onOpenTag = { tag ->
                    pendingTagFilter = tag
                    navController.popUpTo { destination ->
                        destination is AppDestination.Grid
                    }
                },
            )

            is AppDestination.History -> NoteHistoryScreen(
                path = it.path,
                onBackClick = { navController.pop() },
                // back to the grid: an editor below in the stack would hold
                // the pre-restore content and could overwrite the restore
                onRestored = {
                    navController.popUpTo { destination ->
                        destination is AppDestination.Grid
                    }
                },
            )

            is AppDestination.DeletedNotes -> DeletedNotesScreen(
                onBackClick = { navController.pop() },
                onRestored = { navController.pop() },
            )

            is AppDestination.Conflicts -> ConflictScreen(
                onBackClick = { navController.pop() },
                onFinished = {
                    navController.pop()
                    // a share/daily capture may have been waiting for this
                    processPendingCaptures()
                },
            )

            is AppDestination.Settings -> SettingsNav(
                onBackClick = { navController.pop() },
                destination = it.settingsDestination,
                onCloseRepo = onCloseRepo
            )
        }
    }
}

private object AppNavTransitionSpec : NavTransitionSpec<AppDestination> {

    override fun NavTransitionScope.getContentTransform(
        action: NavAction,
        from: AppDestination,
        to: AppDestination
    ): ContentTransform {

        return when (from) {
            is AppDestination.Edit -> crossFade()
            AppDestination.Grid -> {
                if (to is AppDestination.Settings) {
                    slide()
                } else {
                    crossFade()
                }
            }

            is AppDestination.Settings -> slide(backWard = true)
            is AppDestination.History -> crossFade()
            AppDestination.DeletedNotes -> crossFade()
            AppDestination.Conflicts -> crossFade()
        }
    }
}

