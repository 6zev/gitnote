package io.github.wiiznokes.gitnote

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.time.LocalDate

/**
 * Entry points that come from outside the app UI: the home-screen widget,
 * the launcher shortcuts and the share sheet. MainActivity turns the intent
 * into an [ExternalAction] and the navigation layer performs it once the
 * repository (and the app lock) allow it.
 */
sealed interface ExternalAction {
    /** Open the editor on a blank note. */
    data object NewNote : ExternalAction

    /** Open (creating if needed) the daily note of [date]. */
    data class DailyNote(val date: LocalDate) : ExternalAction

    /** Open an existing note by repository-relative path. */
    data class OpenNote(val relativePath: String) : ExternalAction

    /** Create a note in the inbox folder from shared text. */
    data class Share(val subject: String?, val text: String) : ExternalAction

    /** Replay queued share/daily requests (after setup / conflict fix). */
    data object ProcessPending : ExternalAction

    /** A share this version cannot handle (attachment, empty text...). */
    data object UnsupportedShare : ExternalAction
}

/** An [ExternalAction] plus a sequence number, so repeats are not deduped. */
data class ExternalActionRequest(val id: Long, val action: ExternalAction)

object QuickCaptureIntents {

    const val ACTION_NEW_NOTE = "io.github.wiiznokes.gitnote.action.NEW_NOTE"
    const val ACTION_DAILY_NOTE = "io.github.wiiznokes.gitnote.action.DAILY_NOTE"
    const val ACTION_OPEN_NOTE = "io.github.wiiznokes.gitnote.action.OPEN_NOTE"
    const val EXTRA_NOTE_PATH = "io.github.wiiznokes.gitnote.extra.NOTE_PATH"

    fun newNoteIntent(context: Context): Intent =
        baseIntent(context, ACTION_NEW_NOTE, "gitnote://quick/new-note")

    fun dailyNoteIntent(context: Context): Intent =
        baseIntent(context, ACTION_DAILY_NOTE, "gitnote://quick/daily-note")

    fun openAppIntent(context: Context): Intent =
        baseIntent(context, Intent.ACTION_MAIN, "gitnote://quick/open")

    fun openNoteIntent(context: Context, relativePath: String): Intent =
        baseIntent(context, ACTION_OPEN_NOTE, "gitnote://quick/open-note")
            .putExtra(EXTRA_NOTE_PATH, relativePath)

    private fun baseIntent(context: Context, action: String, data: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            this.action = action
            this.data = Uri.parse(data)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    /**
     * Parse an incoming intent. Returns null for intents that are not quick
     * capture (normal launch, auth callback...).
     */
    fun parse(intent: Intent?): ExternalAction? {
        if (intent == null) return null
        return when (intent.action) {
            ACTION_NEW_NOTE -> ExternalAction.NewNote
            ACTION_DAILY_NOTE -> ExternalAction.DailyNote(LocalDate.now())
            ACTION_OPEN_NOTE -> intent.getStringExtra(EXTRA_NOTE_PATH)
                ?.takeIf { it.isNotBlank() }
                ?.let { ExternalAction.OpenNote(it) }

            Intent.ACTION_SEND -> parseShare(intent)
            Intent.ACTION_PROCESS_TEXT -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
                    ?.toString()
                if (text.isNullOrBlank()) {
                    ExternalAction.UnsupportedShare
                } else {
                    ExternalAction.Share(subject = null, text = text)
                }
            }

            else -> null
        }
    }

    private fun parseShare(intent: Intent): ExternalAction {
        val type = intent.type.orEmpty()
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        // attachments belong to a later package: say so instead of silently
        // dropping the shared content
        if (!type.startsWith("text/") || text.isNullOrBlank() ||
            intent.hasExtra(Intent.EXTRA_STREAM)
        ) {
            return ExternalAction.UnsupportedShare
        }
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?.takeIf { it.isNotBlank() }
        return ExternalAction.Share(subject = subject, text = text)
    }
}
