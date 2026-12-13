package io.github.wiiznokes.gitnote.manager

/**
 * Path of the copy created by "keep both" conflict resolution:
 * `folder/note.md` -> `folder/note (conflict copy).md`, numbered when that
 * name is already taken so an existing file is never overwritten.
 */
fun conflictCopyPath(path: String, exists: (String) -> Boolean): String {
    val folder = path.substringBeforeLast("/", missingDelimiterValue = "")
    val fileName = path.substringAfterLast("/")
    val dot = fileName.lastIndexOf('.')
    val base = if (dot > 0) fileName.substring(0, dot) else fileName
    val extension = if (dot > 0) fileName.substring(dot) else ""

    fun candidate(suffix: String): String {
        val name = "$base (conflict copy$suffix)$extension"
        return if (folder.isEmpty()) name else "$folder/$name"
    }

    var candidate = candidate("")
    var number = 2
    while (exists(candidate)) {
        candidate = candidate(" $number")
        number++
    }
    return candidate
}
