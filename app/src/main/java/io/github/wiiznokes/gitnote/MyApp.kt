package io.github.wiiznokes.gitnote

import android.app.Application
import android.util.Log
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

const val TAG = "MyApp (Application)"

class MyApp : Application() {

    companion object {
        lateinit var appModule: AppModule
    }

    private val scope = MainScope()
    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "onCreate")

        appModule = AppModuleImpl(this)


        scope.launch {
            appModule.appPreferences.preload()
            // move credentials of older versions to encrypted storage
            try {
                appModule.appPreferences.migrateSecrets()
            } catch (e: Exception) {
                // plaintext is kept on failure, migration retries next start
                Log.w(TAG, "secret migration failed: ${e.javaClass.simpleName}")
            }
        }
    }
}