package io.github.wiiznokes.gitnote.ui.screen.app

import android.util.Log
import androidx.compose.animation.ContentTransform
import androidx.compose.runtime.Composable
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
import io.github.wiiznokes.gitnote.helper.NoteSaver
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


private const val TAG = "AppScreen"

@Composable
fun AppScreen(
    appDestination: AppDestination,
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

    AnimatedNavHost(
        controller = navController,
        transitionSpec = AppNavTransitionSpec
    ) {
        when (it) {

            is AppDestination.Grid -> {
                GridScreen(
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
                onFinished = { navController.pop() },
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

