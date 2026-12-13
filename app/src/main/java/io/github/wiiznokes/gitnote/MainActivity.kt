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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
    }


    val authFlow: MutableSharedFlow<String> = MutableSharedFlow(replay = 0)

    private var locked by mutableStateOf(false)
    private var lastBackgroundAt: Long = 0L
    private var firstStart = true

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
                            Destination.App(AppDestination.Grid)
                        } else {
                            Destination.Setup(SetupDestination.Main)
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
                                }
                            )
                        }


                        is Destination.App -> AppScreen(
                            appDestination = navDestination.appDestination,
                            onCloseRepo = {
                                navController.popAll()
                                navController.navigate(Destination.Setup(SetupDestination.Main))
                            }
                        )
                    }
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.d(TAG, "onNewIntent $intent")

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