package io.github.wiiznokes.gitnote.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.util.Log
import android.widget.RemoteViews
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.QuickCaptureIntents
import io.github.wiiznokes.gitnote.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "QuickCaptureWidget"

/**
 * Home-screen quick-capture widget, built with classic RemoteViews instead
 * of Glance: three buttons and one recent-note line do not justify a new
 * dependency (and its WorkManager runtime) in an app that just got faster.
 *
 * The widget only reads the most recent note title/time from the index
 * (one indexed query, no repository scan, no git), never polls
 * (updatePeriodMillis=0) and is refreshed by [requestUpdate] when notes
 * change. When the app lock is enabled the recent note is hidden: the home
 * screen must not leak what the lock protects.
 */
class QuickCaptureWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        // reading preferences/index is IO: keep the broadcast receiver light
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val views = buildViews(context)
                appWidgetIds.forEach { id ->
                    appWidgetManager.updateAppWidget(id, views)
                }
            } catch (e: Exception) {
                Log.w(TAG, "widget update failed: ${e.message}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_quick_capture)
        val prefs = MyApp.appModule.appPreferences
        val isInit = prefs.isInit.get()
        val locked = prefs.appLockEnabled.get()

        views.setOnClickPendingIntent(
            R.id.widget_new_note,
            activityPendingIntent(context, 1, QuickCaptureIntents.newNoteIntent(context)),
        )
        views.setOnClickPendingIntent(
            R.id.widget_daily_note,
            activityPendingIntent(context, 2, QuickCaptureIntents.dailyNoteIntent(context)),
        )
        views.setOnClickPendingIntent(
            R.id.widget_open_app,
            activityPendingIntent(context, 3, QuickCaptureIntents.openAppIntent(context)),
        )

        val recent = if (isInit && !locked) {
            try {
                MyApp.appModule.storageManager.mostRecentNote()
            } catch (e: Exception) {
                Log.w(TAG, "can't read recent note: ${e.message}")
                null
            }
        } else {
            null
        }

        when {
            !isInit -> {
                views.setTextViewText(
                    R.id.widget_recent_title,
                    context.getString(R.string.widget_setup_needed),
                )
                views.setTextViewText(R.id.widget_recent_time, "")
                views.setOnClickPendingIntent(
                    R.id.widget_recent,
                    activityPendingIntent(
                        context, 3, QuickCaptureIntents.openAppIntent(context)
                    ),
                )
            }

            locked -> {
                views.setTextViewText(
                    R.id.widget_recent_title,
                    context.getString(R.string.app_locked),
                )
                views.setTextViewText(R.id.widget_recent_time, "")
                views.setOnClickPendingIntent(
                    R.id.widget_recent,
                    activityPendingIntent(
                        context, 3, QuickCaptureIntents.openAppIntent(context)
                    ),
                )
            }

            recent == null -> {
                views.setTextViewText(
                    R.id.widget_recent_title,
                    context.getString(R.string.widget_no_notes),
                )
                views.setTextViewText(R.id.widget_recent_time, "")
                views.setOnClickPendingIntent(
                    R.id.widget_recent,
                    activityPendingIntent(
                        context, 1, QuickCaptureIntents.newNoteIntent(context)
                    ),
                )
            }

            else -> {
                views.setTextViewText(
                    R.id.widget_recent_title,
                    recent.fileName.substringBeforeLast('.'),
                )
                views.setTextViewText(
                    R.id.widget_recent_time,
                    DateUtils.getRelativeTimeSpanString(
                        recent.lastModifiedTimeMillis,
                        System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.widget_recent,
                    activityPendingIntent(
                        context,
                        4,
                        QuickCaptureIntents.openNoteIntent(context, recent.relativePath),
                    ),
                )
            }
        }

        return views
    }

    private fun activityPendingIntent(
        context: Context,
        requestCode: Int,
        intent: Intent,
    ): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        /** Refresh every placed widget; cheap no-op when there is none. */
        fun requestUpdate(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, QuickCaptureWidgetProvider::class.java)
                )
                if (ids.isEmpty()) return
                val intent = Intent(context, QuickCaptureWidgetProvider::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                context.sendBroadcast(intent)
            } catch (e: Exception) {
                Log.w(TAG, "widget refresh failed: ${e.message}")
            }
        }
    }
}
