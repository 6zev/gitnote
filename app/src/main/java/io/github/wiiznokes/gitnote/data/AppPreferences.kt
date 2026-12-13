package io.github.wiiznokes.gitnote.data

import android.content.Context
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.manager.DEFAULT_ASSETS_FOLDER
import io.github.wiiznokes.gitnote.manager.DEFAULT_DAILY_FOLDER
import io.github.wiiznokes.gitnote.manager.DEFAULT_DAILY_TEMPLATE
import io.github.wiiznokes.gitnote.manager.DEFAULT_INBOX_FOLDER
import io.github.wiiznokes.gitnote.manager.PreferencesManager
import io.github.wiiznokes.gitnote.manager.SecretCrypto
import io.github.wiiznokes.gitnote.manager.SecretMigrationAction
import io.github.wiiznokes.gitnote.manager.SecretPreference
import io.github.wiiznokes.gitnote.manager.secretMigrationAction
import io.github.wiiznokes.gitnote.provider.ProviderType
import io.github.wiiznokes.gitnote.provider.UserInfo
import io.github.wiiznokes.gitnote.ui.model.Cred
import io.github.wiiznokes.gitnote.ui.model.CredType
import io.github.wiiznokes.gitnote.ui.model.GitAuthor
import io.github.wiiznokes.gitnote.ui.model.NoteMinWidth
import io.github.wiiznokes.gitnote.ui.model.NoteViewType
import io.github.wiiznokes.gitnote.ui.model.SortOrder
import io.github.wiiznokes.gitnote.ui.model.StorageConfiguration
import io.github.wiiznokes.gitnote.ui.theme.Theme
import kotlinx.coroutines.runBlocking
import kotlin.io.path.pathString

class AppPreferences(
    context: Context
) : PreferencesManager(context, "settings") {

    companion object {
        val appStorageRepoPath =
            MyApp.appModule.context.filesDir.toPath().resolve("repo").pathString
        const val DEFAULT_USERNAME = "gitnote"
    }

    val dynamicColor = booleanPreference("dynamicColor", true)
    val theme = enumPreference("theme", Theme.SYSTEM)

    val isInit = booleanPreference("isInit", false)
    val databaseCommit = stringPreference("")

    private val repoPath = stringPreference("repoPath")

    suspend fun repoPath(): String {
        if (!isInit.get()) {
            throw Exception("calling repoPath function with no repo initialized")
        }

        return when (storageConfig.get()) {
            StorageConfig.App -> appStorageRepoPath
            StorageConfig.Device -> repoPath.get()
        }
    }

    fun repoPathBlocking(): String = runBlocking { repoPath() }


    fun repoPathSafely(): String {
        return try {
            repoPathBlocking()
        } catch (e: Exception) {
            ""
        }
    }

    val remoteUrl = stringPreference("remoteUrl", "")

    val credType = enumPreference("credType", CredType.None)

    val gitAuthorName = stringPreference("gitAuthorName", "")
    val gitAuthorEmail = stringPreference("gitAuthorEmail", "")

    suspend fun gitAuthor(): GitAuthor {
        return GitAuthor(
            name = gitAuthorName.get().takeIf { !it.isMissingIdentity() } ?: DEFAULT_USERNAME,
            email = gitAuthorEmail.get().takeIf { !it.isMissingIdentity() } ?: ""
        )
    }

    /**
     * The provider is tried first, then the author of the repo commits (it can
     * be the only source of a usable address when the token has no `user:email`
     * scope), and a value that is empty or the string "null" is never kept.
     */
    suspend fun applyGitAuthorDefaults(userInfo: UserInfo?, author: GitAuthor?) {
        if (gitAuthorName.get().isMissingIdentity()) {
            listOfNotNull(userInfo?.username, author?.name)
                .firstOrNull { !it.isMissingIdentity() }
                ?.let { gitAuthorName.update(it) }
        }
        if (gitAuthorEmail.get().isMissingIdentity()) {
            listOfNotNull(userInfo?.email, author?.email)
                .firstOrNull { !it.isMissingIdentity() }
                ?.let { gitAuthorEmail.update(it) }
        }
    }

    /**
     * True when the value can not be used as a git identity. "null" is the
     * string that `JSONObject.optString` returns for a json null, some versions
     * of the app stored it.
     */
    suspend fun isGitAuthorMissing(): Boolean {
        return gitAuthorName.get().isMissingIdentity() || gitAuthorEmail.get().isMissingIdentity()
    }

    val userPassUsername = stringPreference("userPassUsername", "")

    // Credentials are encrypted with a Keystore key (SecretPreference).
    // The legacy plaintext preferences only exist for the one-time
    // migration in migrateSecrets() and as a read fallback until it ran.
    private val legacyUserPassPassword = stringPreference("userPassPassword", "")
    val userPassPassword = secretPreference("userPassPassword", legacyUserPassPassword)

    val publicKey = stringPreference("publicKey", "")
    private val legacyPrivateKey = stringPreference("privateKey", "")
    val privateKey = secretPreference("privateKey", legacyPrivateKey)
    private val legacyPassphrase = stringPreference("passphrase", "")
    val passphrase = secretPreference("passphrase", legacyPassphrase)

    private val legacyAppAuthToken = stringPreference("appAuthToken", "")
    val appAuthToken = secretPreference("appAuthToken", legacyAppAuthToken)

    private val secretsToMigrate: List<Pair<io.github.wiiznokes.gitnote.manager.Preference<String>, SecretPreference>>
        get() = listOf(
            legacyUserPassPassword to userPassPassword,
            legacyPrivateKey to privateKey,
            legacyPassphrase to passphrase,
            legacyAppAuthToken to appAuthToken,
        )

    /**
     * Move credentials stored in plaintext by older versions to encrypted
     * storage. The plaintext is cleared only after the ciphertext was
     * written and verified to decrypt back to the same value, so a failure
     * or crash in the middle cannot lose a credential. Safe to call on
     * every start: after migration it is a no-op.
     */
    suspend fun migrateSecrets() {
        for ((legacy, secret) in secretsToMigrate) {
            val plaintext = legacy.get()
            val ciphertext = secret.rawValue()
            val action = secretMigrationAction(
                plaintext = plaintext,
                ciphertext = ciphertext,
                decryptedCiphertext = if (ciphertext.isEmpty()) {
                    null
                } else {
                    SecretCrypto.decrypt(ciphertext)
                },
            )

            when (action) {
                SecretMigrationAction.Nothing -> Unit
                SecretMigrationAction.ClearPlaintext -> legacy.update("")
                SecretMigrationAction.EncryptAndClear,
                SecretMigrationAction.ReEncryptAndClear -> {
                    secret.update(plaintext)
                    // update() already cleared the legacy value; if the
                    // verification fails, restore it so nothing is lost
                    if (secret.get() != plaintext) {
                        legacy.update(plaintext)
                    }
                }
            }
        }
    }

    val appLockEnabled = booleanPreference("appLockEnabled", false)

    suspend fun cred(): Cred? {
        return when (credType.get()) {
            CredType.None -> null
            CredType.UserPassPlainText -> {
                Cred.UserPassPlainText(
                    username = userPassUsername.get(),
                    password = userPassPassword.get()
                )
            }

            CredType.Ssh -> Cred.Ssh(
                publicKey = this.publicKey.get(),
                privateKey = this.privateKey.get(),
                passphrase = this.passphrase.get().ifEmpty { null }
            )
        }
    }

    suspend fun updateCred(cred: Cred?) {
        when (cred) {
            is Cred.Ssh -> {
                credType.update(CredType.Ssh)
                publicKey.update(cred.publicKey)
                privateKey.update(cred.privateKey)
                passphrase.update(cred.passphrase ?: "")
            }

            is Cred.UserPassPlainText -> {
                credType.update(CredType.UserPassPlainText)
                userPassUsername.update(cred.username)
                userPassPassword.update(cred.password)
            }

            null -> credType.update(CredType.None)
        }
    }

    val provider = enumPreference("provider", ProviderType.GitHub)

    val defaultPathForNewNote = stringPreference("defaultPathForNewNote", "")
    val sortOrder = enumPreference("sortOrder", SortOrder.MostRecent)
    val sortOrderFolder = enumPreference("sortOrderFolder", SortOrder.AZ)

    // Pinned notes float to the top of the grid/list. Device-local on
    // purpose: works for every file extension (frontmatter would be
    // markdown-only) and toggling creates no git commit noise.
    val pinnedPaths = setPreference("pinnedPaths", emptySet())

    val noteMinWidth = enumPreference("noteMinWidth", NoteMinWidth.Default)
    val showFullNoteHeight = booleanPreference("showFullNoteHeight", false)
    val noteViewType = enumPreference("noteViewType", NoteViewType.Grid)

    val rememberLastOpenedFolder = booleanPreference("rememberLastOpenedFolder", false)
    val lastOpenedFolder = stringPreference("lastOpenedFolder", "")

    val showFullPathOfNotes = booleanPreference("showFullPathOfNotes", false)

    val defaultExtension = stringPreference("defaultExtension", "md")
    val showLinesNumber = booleanPreference("showLinesNumber", false)

    val folderFilters = setPreference(
        "folderFilters", setOf(
            ".*"
        )
    )

    val storageConfig = enumPreference("storageConfig", StorageConfig.App)

    suspend fun initRepo(storageConfig: StorageConfiguration) {
        databaseCommit.update("")
        isInit.update(true)
        remoteUrl.reset()

        when (storageConfig) {
            StorageConfiguration.App -> {
                this.storageConfig.update(StorageConfig.App)
            }

            is StorageConfiguration.Device -> {
                this.storageConfig.update(StorageConfig.Device)
                repoPath.update(storageConfig.path)
            }
        }
        lastOpenedFolder.update("")
    }

    suspend fun closeRepo() {
        isInit.update(false)
    }

    val isReadOnlyModeActive = booleanPreference("isReadOnlyModeActive", false)

    // Quick capture (widget / share intent / daily note). Folders are
    // relative to the repository root, "" means the root itself. They are
    // validated with validateRelativeFolder before being stored.
    val inboxFolder = stringPreference("inboxFolder", DEFAULT_INBOX_FOLDER)
    val dailyFolder = stringPreference("dailyFolder", DEFAULT_DAILY_FOLDER)
    val dailyTemplate = stringPreference("dailyTemplate", DEFAULT_DAILY_TEMPLATE)

    /** Folder (relative to the repo root) holding note attachments. */
    val assetsFolder = stringPreference("assetsFolder", DEFAULT_ASSETS_FOLDER)

    /**
     * Share / daily-note requests waiting for a usable repository (setup not
     * done yet, or a merge conflict is unresolved), encoded with
     * encodePendingCaptures so shared content survives a restart.
     */
    val pendingQuickCaptures = stringPreference("pendingQuickCaptures", "")

}


enum class StorageConfig {
    App,
    Device
}

fun String?.isMissingIdentity(): Boolean = this.isNullOrEmpty() || this == "null"
