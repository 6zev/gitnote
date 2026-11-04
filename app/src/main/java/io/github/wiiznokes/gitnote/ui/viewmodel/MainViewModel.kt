package io.github.wiiznokes.gitnote.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.data.AppPreferences
import io.github.wiiznokes.gitnote.data.StorageConfig
import io.github.wiiznokes.gitnote.data.platform.NodeFs
import io.github.wiiznokes.gitnote.helper.StoragePermissionHelper
import io.github.wiiznokes.gitnote.helper.UiHelper
import io.github.wiiznokes.gitnote.provider.GithubProvider
import io.github.wiiznokes.gitnote.ui.model.StorageConfiguration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "MainViewModel"

class MainViewModel : ViewModel() {

    val prefs: AppPreferences = MyApp.appModule.appPreferences
    private val gitManager = MyApp.appModule.gitManager
    val uiHelper: UiHelper = MyApp.appModule.uiHelper

    private val storageManager = MyApp.appModule.storageManager


    suspend fun tryInit(): Boolean {

        if (!prefs.isInit.get()) {
            return false
        }

        val storageConfig = when (prefs.storageConfig.get()) {
            StorageConfig.App -> {
                StorageConfiguration.App
            }

            StorageConfig.Device -> {
                if (!StoragePermissionHelper.isPermissionGranted()) {
                    return false
                }
                val repoPath = try {
                    prefs.repoPath()
                } catch (_: Exception) {
                    return false
                }
                StorageConfiguration.Device(repoPath)
            }
        }

        if (!NodeFs.Folder.fromPath(storageConfig.repoPath()).exist()) {
            return false
        }

        gitManager.openRepo(storageConfig.repoPath()).onFailure {
            return false
        }
        prefs.applyGitAuthorDefaults(null, gitManager.currentSignature())

        CoroutineScope(Dispatchers.IO).launch {
            refreshGitAuthor()

            // local index first (fast, so the notes show up quickly), then the
            // network sync which can take a while
            storageManager.updateDatabase()
            storageManager.updateDatabaseAndRepo()
        }

        return true
    }

    /**
     * The git identity can be unknown: github returns a null email for most
     * accounts, and an older version of the app stored the string "null" for
     * it. Ask the provider again with the token of the last login.
     */
    private suspend fun refreshGitAuthor() {
        if (!prefs.isGitAuthorMissing()) return

        val token = prefs.appAuthToken.get()
        if (token.isEmpty()) return

        Log.d(TAG, "refreshing the git author from the provider")

        try {
            val userInfo = GithubProvider().getUserInfo(token)
            prefs.applyGitAuthorDefaults(userInfo, null)
        } catch (e: Exception) {
            Log.w(TAG, "can't refresh the git author: ${e.message}")
        }
    }

}
