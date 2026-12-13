package io.github.wiiznokes.gitnote.manager

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import io.github.wiiznokes.gitnote.manager.PreferencesManager.Companion.editor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking

/**
 * Credentials live in their own DataStore file so it can be excluded from
 * backup (see res/xml/backup_rules.xml) without losing the other settings.
 * Values there are ciphertext, see [SecretCrypto].
 */
private val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "secrets"
)

abstract class PreferencesManager(private val context: Context, name: String) {
    private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = name)
    protected val dataStore get() = context.dataStore
    protected val secretsDataStore get() = context.secretsDataStore

    suspend fun preload() {
        dataStore.data.first()
    }

    protected fun stringPreference(key: String, default: String = "") =
        StringPreference(dataStore, key, default)

    protected fun booleanPreference(key: String, default: Boolean) =
        BooleanPreference(dataStore, key, default)

    protected fun intPreference(key: String, default: Int) = IntPreference(dataStore, key, default)

    protected fun floatPreference(key: String, default: Float) =
        FloatPreference(dataStore, key, default)


    protected fun setPreference(key: String, default: Set<String>) =
        SetPreference(dataStore, key, default)

    /**
     * A credential encrypted with a Keystore key. [legacy] is where older
     * versions stored it in plaintext: it is read as a fallback until the
     * migration cleared it, and cleared on every write.
     */
    protected fun secretPreference(
        key: String,
        legacy: Preference<String>,
    ) = SecretPreference(StringPreference(secretsDataStore, key, ""), legacy)

    protected inline fun <reified E : Enum<E>> enumPreference(
        key: String,
        default: E
    ) = EnumPreference(dataStore, key, default, enumValues())

    companion object {
        suspend inline fun DataStore<Preferences>.editor(crossinline block: EditorContext.() -> Unit) {
            edit {
                EditorContext(it).run(block)
            }
        }
    }
}

class EditorContext(private val prefs: MutablePreferences) {
    var <T> Preference<T>.value
        get() = prefs.run { read() }
        set(value) = prefs.run { write(value) }
}

abstract class Preference<T>(
    private val dataStore: DataStore<Preferences>,
    protected val default: T
) {
    internal abstract fun Preferences.read(): T
    internal abstract fun MutablePreferences.write(value: T)

    /**
     * Last known value. [getAsState] used to runBlocking on the main thread
     * at every call site's first composition; with the cache that blocking
     * read happens at most once per preference.
     */
    @Volatile
    private var cached: T? = null

    private val flow = dataStore.data
        .map { with(it) { read() } ?: default }
        .onEach { cached = it }
        .distinctUntilChanged()

    fun getFlow() = flow

    internal fun rawFlow(): Flow<T> = flow

    suspend fun get(): T = flow.first()

    fun getBlocking(): T = cached ?: runBlocking { get() }

    @Composable
    fun getAsState() = flow.collectAsStateWithLifecycle(initialValue = remember {
        getBlocking()
    })

    suspend fun update(value: T) {
        dataStore.editor {
            this@Preference.value = value
        }
        // keep the cache in sync even if nobody collects the flow
        cached = value
    }

    suspend fun reset() {
        dataStore.editor {
            this@Preference.value = default
        }
        cached = default
    }
}

class EnumPreference<E : Enum<E>>(
    dataStore: DataStore<Preferences>,
    key: String,
    default: E,
    private val enumValues: Array<E>
) : Preference<E>(dataStore, default) {
    private val key = stringPreferencesKey(key)
    override fun Preferences.read() =
        this[key]?.let { name ->
            enumValues.find { it.name == name }
        } ?: default

    override fun MutablePreferences.write(value: E) {
        this[key] = value.name
    }
}

abstract class BasePreference<T>(dataStore: DataStore<Preferences>, default: T) :
    Preference<T>(dataStore, default) {
    protected abstract val key: Preferences.Key<T>
    override fun Preferences.read() = this[key] ?: default
    override fun MutablePreferences.write(value: T) {
        this[key] = value
    }
}

class StringPreference(
    dataStore: DataStore<Preferences>,
    key: String,
    default: String
) : BasePreference<String>(dataStore, default) {
    override val key = stringPreferencesKey(key)
}

class BooleanPreference(
    dataStore: DataStore<Preferences>,
    key: String,
    default: Boolean
) : BasePreference<Boolean>(dataStore, default) {
    override val key = booleanPreferencesKey(key)
}

class IntPreference(
    dataStore: DataStore<Preferences>,
    key: String,
    default: Int
) : BasePreference<Int>(dataStore, default) {
    override val key = intPreferencesKey(key)
}

class FloatPreference(
    dataStore: DataStore<Preferences>,
    key: String,
    default: Float
) : BasePreference<Float>(dataStore, default) {
    override val key = floatPreferencesKey(key)
}

class SetPreference(
    dataStore: DataStore<Preferences>,
    key: String,
    default: Set<String>
) : BasePreference<Set<String>>(dataStore, default) {
    override val key = stringSetPreferencesKey(key)
}



/**
 * A string preference whose stored value is AES-GCM ciphertext (see
 * [SecretCrypto]). Same get/update/getAsState shape as [Preference] so call
 * sites do not change.
 */
class SecretPreference(
    private val stored: StringPreference,
    private val legacy: Preference<String>,
) {
    /** The raw ciphertext currently stored ("" when unset). */
    suspend fun rawValue(): String = stored.get()

    suspend fun get(): String {
        val ciphertext = stored.get()
        if (ciphertext.isNotEmpty()) {
            SecretCrypto.decrypt(ciphertext)?.let { return it }
        }
        // not migrated yet, or decryption failed: the plaintext of older
        // versions is still the source of truth
        return legacy.get()
    }

    fun getBlocking(): String = runBlocking { get() }

    @Composable
    fun getAsState() = stored.rawFlow()
        .map { ciphertext ->
            if (ciphertext.isEmpty()) "" else SecretCrypto.decrypt(ciphertext) ?: ""
        }
        .distinctUntilChanged()
        .collectAsStateWithLifecycle(initialValue = remember { getBlocking() })

    suspend fun update(value: String) {
        stored.update(if (value.isEmpty()) "" else SecretCrypto.encrypt(value))
        // a stale plaintext must never resurrect an old credential
        if (legacy.get().isNotEmpty()) {
            legacy.update("")
        }
    }

    suspend fun reset() = update("")
}
