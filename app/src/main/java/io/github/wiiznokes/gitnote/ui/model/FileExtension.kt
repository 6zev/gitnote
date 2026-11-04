package io.github.wiiznokes.gitnote.ui.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import java.io.Serializable


// todo: add more or find another solution
// https://www.reddit.com/r/Kotlin/comments/195k46c/lib_for_filtering_ascii_files/


@Parcelize
sealed class FileExtension(val text: String) : Parcelable, Serializable {


    class Md : FileExtension("md")
    class Txt : FileExtension("txt")
    class Adoc : FileExtension("adoc")
    class Asciidoc : FileExtension("asciidoc")

    /**
     * A source code or a config file: it is indexed and edited like a text
     * file, the editor only switches to a monospace font.
     */
    class Code(private val codeText: String) : FileExtension(codeText) {
        override fun isCode(): Boolean = true
    }

    /**
     * Any other extension, typed by the user. Whether it is supported or not
     * only depends on the rust side (`supported_extensions/text.txt`).
     */
    class Other(private val customText: String) : FileExtension(customText)

    open fun isCode(): Boolean = false

    companion object {

        /**
         * Extensions of the rust side text list, so a note with one of them can
         * be created, renamed and edited in the app.
         */
        private val codeExtensions = listOf(
            "py", "go", "rs", "js", "ts", "tsx", "jsx", "java", "kt", "kts",
            "c", "h", "hpp", "cpp", "cs", "php", "rb", "sh", "bash", "zsh",
            "sql", "json", "yaml", "yml", "toml", "ini", "cfg", "env",
            "properties", "gradle", "html", "css", "scss", "sass", "less",
            "xml", "lua", "pl", "r", "jl", "ex", "erl", "ml", "swift", "dart",
            "vue", "svelte", "zig", "hs", "scala", "groovy", "ps1", "bat",
            "makefile", "cmake", "dockerfile", "nim", "v", "tex", "csv",
            "tsv", "diff", "patch", "log",
        )

        val entries: List<FileExtension> =
            listOf(Md(), Txt(), Adoc(), Asciidoc()) + codeExtensions.map { Code(it) }

        fun match(extension: String): FileExtension {
            entries.forEach {
                if (it.text.equals(extension, ignoreCase = true)) {
                    return it
                }
            }
            return Other(extension)
        }
    }

    override fun toString(): String {
        return text
    }
}
