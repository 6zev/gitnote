package io.github.wiiznokes.gitnote

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.olshevski.navigation.reimagined.AnimatedNavHost
import dev.olshevski.navigation.reimagined.NavBackHandler
import dev.olshevski.navigation.reimagined.navigate
import dev.olshevski.navigation.reimagined.popAll
import dev.olshevski.navigation.reimagined.popUpTo
import dev.olshevski.navigation.reimagined.rememberNavController
import io.github.wiiznokes.gitnote.manager.APP_LOCK_TIMEOUT_MS
import io.github.wiiznokes.gitnote.manager.AttachmentImporter
import io.github.wiiznokes.gitnote.manager.LARGE_ATTACHMENT_BYTES
import io.github.wiiznokes.gitnote.manager.PendingCapture
import io.github.wiiznokes.gitnote.manager.PendingCaptureType
import io.github.wiiznokes.gitnote.manager.dailyNoteName
import io.github.wiiznokes.gitnote.manager.canUseAppLock
import io.github.wiiznokes.gitnote.manager.showAppLockPrompt
import io.github.wiiznokes.gitnote.ui.destination.AppDestination
import io.github.wiiznokes.gitnote.ui.destination.Destination
import io.github.wiiznokes.gitnote.ui.destination.SetupDestination
import io.github.wiiznokes.gitnote.ui.screen.app.AppScreen
import io.github.wiiznokes.gitnote.ui.screen.setup.SetupNav
import io.github.wiiznokes.gitnote.ui.theme.GitNoteTheme
import io.github.wiiznokes.gitnote.ui.theme.Theme
import io.github.wiiznokes.gitnote.ui.viewmodel.MainViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val KEY_INITIAL_INTENT_HANDLED = "initialIntentHandled"
    }


    val authFlow: MutableSharedFlow<String> = MutableSharedFlow(replay = 0)

    private var locked by mutableStateOf(false)
    private var lastBackgroundAt: Long = 0L
    private var firstStart = true

    /**
     * Quick-capture action waiting to be performed by the navigation layer.
     * It is only handed over once the app is unlocked, so a share/widget tap
     * can never bypass the app lock.
     */
    private var externalActionRequest by mutableStateOf<ExternalActionRequest?>(null)
    private var nextExternalActionId = 1L
    private var initialIntentHandled = false

    /**
     * A shared-files capture whose total size is above the warning
     * threshold: the files are already copied to staging, but nothing is
     * queued (or written to the repo) until the user confirms, because a
     * big file permanently inflates the git history.
     */
    private var largeShareCapture by mutableStateOf<PendingCapture?>(null)

    private fun requestExternalAction(action: ExternalAction) {
        externalActionRequest = ExternalActionRequest(nextExternalActionId++, action)
    }

    /**
     * Turn a widget / shortcut / share intent into an [ExternalAction].
     *
     * Share and daily-note requests are persisted in the pending-capture
     * queue first: if the process dies, the repository is not set up yet or
     * a merge conflict is unresolved, the content is replayed later instead
     * of being lost. Processing the queue is idempotent, so an intent
     * redelivered after a rotation cannot create a duplicate note.
     */
    private fun handleExternalIntent(intent: Intent?) {
        when (val action = QuickCaptureIntents.parse(intent)) {
            null -> Unit
            ExternalAction.UnsupportedShare -> {
                MyApp.appModule.uiHelper.makeToast(
                    getString(R.string.share_unsupported)
                )
            }
            is ExternalAction.Share -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    MyApp.appModule.storageManager.enqueuePendingCapture(
                        PendingCapture(
                            id = java.util.UUID.randomUUID().toString(),
                            type = PendingCaptureType.Share,
                            subject = action.subject.orEmpty(),
                            text = action.text,
                            date = "",
                            createdAtMillis = System.currentTimeMillis(),
                        )
                    )
                    withContext(Dispatchers.Main) {
                        requestExternalAction(ExternalAction.ProcessPending)
                    }
                }
            }
            is ExternalAction.ShareFiles -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    // copy the bytes out of the content URIs right away:
                    // the read grant of a share intent is temporary
                    val captureId = java.util.UUID.randomUUID().toString()
                    val (staged, skipped) = AttachmentImporter.stageSharedFiles(
                        context = this@MainActivity,
                        captureId = captureId,
                        uris = action.uris,
                    )
                    if (skipped.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            MyApp.appModule.uiHelper.makeToast(
                                getString(
                                    R.string.attachment_skipped,
                                    skipped.joinToString(", "),
                                )
                            )
                        }
                    }
                    if (staged.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            MyApp.appModule.uiHelper.makeToast(
                                getString(R.string.share_unsupported)
                            )
                        }
                        return@launch
                    }
                    val capture = PendingCapture(
                        id = captureId,
                        type = PendingCaptureType.ShareFiles,
                        subject = action.subject.orEmpty(),
                        text = action.text,
                        date = "",
                        createdAtMillis = System.currentTimeMillis(),
                        attachments = staged,
                    )
                    if (staged.sumOf { it.sizeBytes } > LARGE_ATTACHMENT_BYTES) {
                        withContext(Dispatchers.Main) {
                            largeShareCapture = capture
                        }
                    } else {
                        MyApp.appModule.storageManager.enqueuePendingCapture(capture)
                        withContext(Dispatchers.Main) {
                            requestExternalAction(ExternalAction.ProcessPending)
                        }
                    }
                }
            }
            is ExternalAction.DailyNote -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    MyApp.appModule.storageManager.enqueuePendingCapture(
                        PendingCapture(
                            id = java.util.UUID.randomUUID().toString(),
                            type = PendingCaptureType.Daily,
                            subject = "",
                            text = "",
                            date = dailyNoteName(action.date),
                            createdAtMillis = System.currentTimeMillis(),
                        )
                    )
                    withContext(Dispatchers.Main) {
                        requestExternalAction(ExternalAction.ProcessPending)
                    }
                }
            }
            else -> requestExternalAction(action)
        }
    }

    override fun onStart() {
        super.onStart()

        val prefs = MyApp.appModule.appPreferences
        val lockEnabled = prefs.appLockEnabled.getBlocking()

        if (lockEnabled) {
            // keep note content out of screenshots and the recents thumbnail
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        if (!lockEnabled) {
            locked = false
        } else if (!canUseAppLock(this)) {
            // The screen lock was removed after enabling the app lock:
            // disable it instead of locking the user out.
            Log.w(TAG, "app lock enabled but device cannot authenticate, disabling")
            lifecycleScope.launch(Dispatchers.IO) {
                prefs.appLockEnabled.update(false)
            }
            locked = false
        } else if (firstStart ||
            System.currentTimeMillis() - lastBackgroundAt >= APP_LOCK_TIMEOUT_MS
        ) {
            locked = true
        }
        firstStart = false
    }

    private fun promptUnlock() {
        showAppLockPrompt(
            activity = this,
            title = getString(R.string.app_locked),
            subtitle = getString(R.string.unlock_to_continue),
            onSuccess = { locked = false },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d(TAG, "onCreate")

        // On a recreation (rotation, process death) the launching intent is
        // delivered again: it was already handled, and a share/daily request
        // is safe in the pending queue, so do not handle it twice.
        initialIntentHandled =
            savedInstanceState?.getBoolean(KEY_INITIAL_INTENT_HANDLED) == true
        if (!initialIntentHandled) {
            initialIntentHandled = true
            handleExternalIntent(intent)
        }

        setContent {

            val vm: MainViewModel = viewModel()

            val theme by vm.prefs.theme.getAsState()
            val dynamicColor by vm.prefs.dynamicColor.getAsState()


            GitNoteTheme(
                darkTheme = (theme == Theme.SYSTEM && isSystemInDarkTheme()) || theme == Theme.DARK,
                dynamicColor = dynamicColor
            ) {

                // The repository is opened (and the index loaded) in background:
                // doing it on the main thread made the whole start up janky.
                var startDestination: Destination? by remember {
                    mutableStateOf<Destination?>(null)
                }

                LaunchedEffect(Unit) {
                    startDestination = withContext(Dispatchers.IO) {
                        if (vm.tryInit()) {
                            // captures queued by an earlier session (setup
                            // finished elsewhere, conflict resolved, process
                            // killed) are replayed on this start
                            if (externalActionRequest == null &&
                                MyApp.appModule.storageManager
                                    .pendingCaptures().isNotEmpty()
                            ) {
                                withContext(Dispatchers.Main) {
                                    requestExternalAction(
                                        ExternalAction.ProcessPending
                                    )
                                }
                            }
                            Destination.App(AppDestination.Grid)
                        } else {
                            Destination.Setup(SetupDestination.Main)
                        }
                    }
                }

                // Widget/shortcut actions that need a repository cannot run
                // during setup: explain instead of silently dropping them.
                // Share/daily requests are already queued and replay after
                // setup, so they are not touched here.
                var setupToastShownFor by remember { mutableStateOf<Long?>(null) }
                LaunchedEffect(startDestination, externalActionRequest, locked) {
                    val request = externalActionRequest
                    if (!locked &&
                        startDestination is Destination.Setup &&
                        request != null
                    ) {
                        when (request.action) {
                            is ExternalAction.NewNote,
                            is ExternalAction.OpenNote -> {
                                MyApp.appModule.uiHelper.makeToast(
                                    getString(R.string.setup_needed_first)
                                )
                                externalActionRequest = null
                            }
                            // queued share/daily: reassure, keep the request
                            // so it replays right after setup
                            ExternalAction.ProcessPending -> {
                                if (setupToastShownFor != request.id) {
                                    setupToastShownFor = request.id
                                    MyApp.appModule.uiHelper.makeToast(
                                        getString(R.string.share_pending_setup)
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }

                val destination = startDestination

                if (destination == null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                    return@GitNoteTheme
                }

                Box(modifier = Modifier.fillMaxSize()) {
                val navController =
                    rememberNavController(startDestination = destination)

                NavBackHandler(navController)

                AnimatedNavHost(
                    controller = navController
                ) { navDestination ->
                    when (navDestination) {
                        is Destination.Setup -> {
                            SetupNav(
                                startDestination = navDestination.setupDestination,
                                authFlow = authFlow,
                                onSetupSuccess = {
                                    navController.popUpTo(
                                        inclusive = true
                                    ) {
                                        it is Destination.Setup
                                    }
                                    navController.navigate(Destination.App(AppDestination.Grid))
                                    // replay a share/daily request that was
                                    // waiting for the repository
                                    if (externalActionRequest == null) {
                                        requestExternalAction(
                                            ExternalAction.ProcessPending
                                        )
                                    }
                                }
                            )
                        }


                        is Destination.App -> AppScreen(
                            appDestination = navDestination.appDestination,
                            // never perform an external action behind the
                            // app lock: it runs right after unlocking
                            externalActionRequest =
                                if (locked) null else externalActionRequest,
                            onExternalActionConsumed = { id ->
                                if (externalActionRequest?.id == id) {
                                    externalActionRequest = null
                                }
                            },
                            onCloseRepo = {
                                navController.popAll()
                                navController.navigate(Destination.Setup(SetupDestination.Main))
                            }
                        )
                    }
                }

                val pendingLargeShare = largeShareCapture
                if (!locked && pendingLargeShare != null) {
                    val totalMb = pendingLargeShare.attachments
                        .sumOf { it.sizeBytes } / (1024 * 1024)
                    AlertDialog(
                        onDismissRequest = {
                            // keep the staged files and the question: only
                            // the explicit buttons decide
                        },
                        title = { Text(stringResource(R.string.large_attachment_title)) },
                        text = {
                            Text(
                                stringResource(
                                    R.string.large_attachment_message,
                                    pendingLargeShare.attachments.size,
                                    totalMb,
                                )
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                largeShareCapture = null
                                lifecycleScope.launch(Dispatchers.IO) {
                                    MyApp.appModule.storageManager
                                        .enqueuePendingCapture(pendingLargeShare)
                                    withContext(Dispatchers.Main) {
                                        requestExternalAction(
                                            ExternalAction.ProcessPending
                                        )
                                    }
                                }
                            }) {
                                Text(stringResource(R.string.add_anyway))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                largeShareCapture = null
                                lifecycleScope.launch(Dispatchers.IO) {
                                    java.io.File(
                                        AttachmentImporter.stagingRoot(this@MainActivity),
                                        pendingLargeShare.id,
                                    ).deleteRecursively()
                                }
                            }) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }

                if (locked) {
                    LaunchedEffect(Unit) { promptUnlock() }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.app_locked),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Button(
                            onClick = { promptUnlock() },
                            modifier = Modifier.padding(top = 16.dp),
                        ) {
                            Text(stringResource(R.string.unlock))
                        }
                    }
                }
                }
            }
        }
    }

    /**
     * The notes are written on disk immediately, but the git commit is
     * debounced: flush it when the app is no longer in the foreground.
     */
    override fun onStop() {
        super.onStop()
        lastBackgroundAt = System.currentTimeMillis()

        lifecycleScope.launch(Dispatchers.IO) {
            MyApp.appModule.storageManager.flushPendingCommit()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_INITIAL_INTENT_HANDLED, initialIntentHandled)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.d(TAG, "onNewIntent $intent")
        setIntent(intent)

        handleExternalIntent(intent)

        val uri = intent.data ?: return
        if (uri.scheme == "gitnote-identity" && uri.host == "register-callback") {
            val code = uri.getQueryParameter("code")

            if (code != null) {
                Log.d(TAG, "received code from intent, sending it...")
                CoroutineScope(Dispatchers.Default).launch {
                    authFlow.emit(code)
                }
            } else {
                Log.w(TAG, "code is null")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()

        Log.d(TAG, "onDestroy")
    }
}