package io.github.wiiznokes.gitnote.manager

import io.github.wiiznokes.gitnote.manager.ExtensionType.Markdown
import io.github.wiiznokes.gitnote.manager.ExtensionType.Text


enum class ExtensionType {
    Text,
    Markdown;
}

/**
 * The native code does a binary search in a lowercase list, and the indexer
 * asks the same few extensions for every file of the repository: both caches
 * avoid one JNI call per file.
 */
private val extensionTypeCache = HashMap<String, ExtensionType?>()
private val extensionSupportedCache = HashMap<String, Boolean>()

fun extensionType(extension: String): ExtensionType? {
    val key = extension.lowercase()

    synchronized(extensionTypeCache) {
        if (extensionTypeCache.containsKey(key)) {
            return extensionTypeCache[key]
        }

        val type = extensionTypeFromNumber(extensionTypeLib(key))
        extensionTypeCache[key] = type
        return type
    }
}

fun isExtensionSupportedCached(extension: String): Boolean {
    val key = extension.lowercase()

    synchronized(extensionSupportedCache) {
        if (extensionSupportedCache.containsKey(key)) {
            return extensionSupportedCache[key] == true
        }

        val supported = isExtensionSupportedLib(key)
        extensionSupportedCache[key] = supported
        return supported
    }
}

private fun extensionTypeFromNumber(num: Int): ExtensionType? =
    when (num) {
        0 -> null
        1 -> Text
        2 -> Markdown
        else -> throw Exception("Invalid number for ExtensionType: ^$num")
    }

private external fun extensionTypeLib(extension: String): Int

external fun isExtensionSupportedLib(extension: String): Boolean