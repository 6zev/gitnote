package io.github.wiiznokes.gitnote.manager

/**
 * Lightweight syntax highlighting for code files, in the MT Manager style:
 * keywords orange, strings green, numbers blue, comments grey, function
 * names amber, builtins purple.
 *
 * This is a single-pass scanner, not a parser: it recognises comments,
 * strings, numbers, identifiers and a few language-specific shapes (JSON /
 * YAML keys, HTML tags, shell variables, diff lines). It is deliberately
 * forgiving — a mis-coloured token in an exotic construct is acceptable,
 * stalling the editor is not. Files past [MAX_HIGHLIGHT_CHARS] are left
 * plain rather than rescanned on every keystroke.
 */

enum class CodeTokenType {
    KEYWORD,
    STRING,
    NUMBER,
    COMMENT,
    FUNCTION,
    BUILTIN,
    TYPE,
    CONSTANT,
    ANNOTATION,
    KEY,
    ADDED,
    REMOVED,
}

data class CodeSpan(val start: Int, val end: Int, val type: CodeTokenType)

const val MAX_HIGHLIGHT_CHARS = 300_000

private class Lang(
    val keywords: Set<String> = emptySet(),
    val builtins: Set<String> = emptySet(),
    val constants: Set<String> = emptySet(),
    val lineComments: List<String> = emptyList(),
    val blockComments: List<Pair<String, String>> = emptyList(),
    val quotes: Set<Char> = setOf('"', '\''),
    val tripleQuotes: Boolean = false,
    val caseInsensitiveKeywords: Boolean = false,
    /** `key:` / `key =` at line start is coloured as a key (config files). */
    val keyValue: Boolean = false,
    /** A string followed by `:` is a key (JSON). */
    val stringKeys: Boolean = false,
    val html: Boolean = false,
    val css: Boolean = false,
    val diff: Boolean = false,
    val shellVariables: Boolean = false,
    val preprocessor: Boolean = false,
    /** Single quotes are short char literals, not strings (Rust lifetimes!). */
    val charLiterals: Boolean = false,
)

private fun words(s: String): Set<String> = s.split(' ').filter { it.isNotEmpty() }.toSet()

private val C_STYLE_COMMENTS = listOf("//")
private val C_BLOCK = listOf("/*" to "*/")
private val HASH = listOf("#")

private fun langFor(extension: String): Lang? = when (extension.lowercase()) {
    "py" -> Lang(
        keywords = words(
            "and as assert async await break class continue def del elif else except " +
                "finally for from global if import in is lambda nonlocal not or pass " +
                "raise return try while with yield match case"
        ),
        builtins = words(
            "print len str int float bool list dict set tuple type isinstance range " +
                "enumerate zip map filter open super self cls sum min max abs sorted " +
                "reversed any all id repr bytes bytearray object property staticmethod " +
                "classmethod"
        ),
        constants = words("None True False"),
        lineComments = HASH,
        tripleQuotes = true,
    )
    "js", "jsx", "ts", "tsx", "vue", "svelte" -> Lang(
        keywords = words(
            "async await break case catch class const continue debugger default delete " +
                "do else export extends finally for from function if import in instanceof " +
                "let new of return static super switch this throw try typeof var void " +
                "while yield interface type enum implements readonly private protected " +
                "public abstract as satisfies keyof"
        ),
        builtins = words(
            "console Math JSON Promise Array Object String Number Boolean Symbol Error " +
                "Map Set WeakMap WeakSet Reflect Proxy Intl Date RegExp parseInt " +
                "parseFloat isNaN require module exports process window document"
        ),
        constants = words("true false null undefined NaN Infinity"),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
        quotes = setOf('"', '\'', '`'),
    )
    "kt", "kts" -> Lang(
        keywords = words(
            "as break class continue do else false for fun if in interface is null " +
                "object package return super this throw true try typealias typeof val " +
                "var when while data sealed inner open abstract final override private " +
                "protected public internal out vararg reified inline noinline crossinline " +
                "suspend lateinit companion init constructor by delegate lazy"
        ),
        builtins = words("println print listOf mapOf setOf arrayOf require check assert"),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
        charLiterals = true,
    )
    "java", "scala", "groovy" -> Lang(
        keywords = words(
            "abstract assert boolean break byte case catch char class const continue " +
                "default do double else enum extends final finally float for goto if " +
                "implements import instanceof int interface long native new package " +
                "private protected public return short static strictfp super switch " +
                "synchronized this throw throws transient try void volatile while var " +
                "record sealed permits val def trait given"
        ),
        constants = words("true false null"),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
    )
    "c", "h", "cpp", "hpp", "cs" -> Lang(
        keywords = words(
            "alignas alignof asm auto bool break case catch char char16_t char32_t " +
                "class concept const consteval constexpr constinit continue co_await " +
                "co_return co_yield decltype default delete do double dynamic_cast else " +
                "enum explicit export extern false float for friend goto if inline int " +
                "long mutable namespace new noexcept nullptr operator private protected " +
                "public register reinterpret_cast requires return short signed sizeof " +
                "static static_assert static_cast struct switch template this thread_local " +
                "throw true try typedef typeid typename union unsigned using virtual void " +
                "volatile wchar_t while override final abstract base event foreach in " +
                "internal is lock out params readonly ref sealed typeof unchecked unsafe " +
                "var async await nameof when yield"
        ),
        constants = words("true false null nullptr NULL"),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
        preprocessor = true,
        charLiterals = true,
    )
    "go" -> Lang(
        keywords = words(
            "break case chan const continue default defer else fallthrough for func go " +
                "goto if import interface map package range return select struct switch " +
                "type var"
        ),
        builtins = words(
            "append cap close complex copy delete imag len make new panic print println " +
                "real recover string int int64 float64 bool byte rune error any"
        ),
        constants = words("true false iota nil"),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
        quotes = setOf('"', '\'', '`'),
        charLiterals = true,
    )
    "rs" -> Lang(
        keywords = words(
            "as async await break const continue crate dyn else enum extern false fn for " +
                "if impl in let loop match mod move mut pub ref return self Self static " +
                "struct super trait true type unsafe use where while"
        ),
        builtins = words(
            "println eprintln print format vec Some None Ok Err String Vec Option Result " +
                "Box"
        ),
        constants = words("true false"),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
        charLiterals = true,
    )
    "swift", "dart" -> Lang(
        keywords = words(
            "associatedtype class deinit enum extension fileprivate func import init " +
                "inout internal let open operator private precedencegroup protocol public " +
                "rethrows static struct subscript typealias var break case continue " +
                "default defer do else fallthrough for guard if in repeat return switch " +
                "where while as Any catch false is nil super self Self throw throws true " +
                "try abstract as assert async await covariant dynamic export external " +
                "factory get implements interface late library mixin new of part required " +
                "set show sync typedef void with yield"
        ),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
    )
    "php" -> Lang(
        keywords = words(
            "abstract and array as break callable case catch class clone const continue " +
                "declare default do echo else elseif empty enddeclare endfor endforeach " +
                "endif endswitch endwhile extends final finally fn for foreach function " +
                "global goto if implements include include_once instanceof insteadof " +
                "interface isset list match namespace new or print private protected " +
                "public require require_once return static switch throw trait try unset " +
                "use var while xor yield"
        ),
        constants = words("true false null"),
        lineComments = listOf("//", "#"),
        blockComments = C_BLOCK,
        shellVariables = true,
    )
    "rb", "pl", "r", "jl", "ex", "erl" -> Lang(
        keywords = words(
            "alias and begin BEGIN break case class def defined do else elsif end " +
                "END ensure false for if in module next nil not or redo rescue retry " +
                "return self super then true undef unless until when while yield " +
                "function local global const struct mutable macro quote import using " +
                "export try catch finally let where"
        ),
        constants = words("true false nil null TRUE FALSE NULL"),
        lineComments = HASH,
    )
    "sh", "bash", "zsh", "ps1", "makefile", "dockerfile", "cmake", "gradle" -> Lang(
        keywords = words(
            "if then else elif fi case esac for while until do done in function select " +
                "time coproc echo export local readonly declare typeset let return exit " +
                "break continue shift set unset source alias FROM RUN COPY ADD ENV ARG " +
                "WORKDIR CMD ENTRYPOINT EXPOSE VOLUME USER LABEL"
        ),
        lineComments = HASH,
        shellVariables = true,
    )
    "lua" -> Lang(
        keywords = words(
            "and break do else elseif end false for function goto if in local nil not " +
                "or repeat return then true until while"
        ),
        constants = words("true false nil"),
        lineComments = listOf("--"),
        blockComments = listOf("--[[" to "]]"),
    )
    "hs", "ml" -> Lang(
        keywords = words(
            "case class data default deriving do else foreign if import in infix " +
                "infixl infixr instance let module newtype of then type where let rec " +
                "fun val andalso orelse"
        ),
        lineComments = listOf("--"),
        blockComments = listOf("{-" to "-}"),
    )
    "sql" -> Lang(
        keywords = words(
            "SELECT FROM WHERE INSERT INTO VALUES UPDATE DELETE CREATE TABLE DROP ALTER " +
                "INDEX JOIN LEFT RIGHT INNER OUTER ON GROUP BY ORDER LIMIT OFFSET AS AND " +
                "OR NOT NULL PRIMARY KEY FOREIGN REFERENCES UNIQUE CHECK DEFAULT SET " +
                "HAVING DISTINCT UNION ALL EXISTS BETWEEN LIKE IS IN CASE WHEN THEN ELSE " +
                "END BEGIN COMMIT ROLLBACK TRANSACTION VIEW TRIGGER"
        ),
        constants = words("TRUE FALSE NULL"),
        lineComments = listOf("--"),
        blockComments = C_BLOCK,
        caseInsensitiveKeywords = true,
    )
    "json" -> Lang(
        constants = words("true false null"),
        quotes = setOf('"'),
        stringKeys = true,
    )
    "yaml", "yml", "toml", "ini", "cfg", "env", "properties" -> Lang(
        constants = words("true false null yes no on off"),
        lineComments = listOf("#", ";"),
        keyValue = true,
    )
    "html", "xml" -> Lang(html = true)
    "css", "scss", "sass", "less" -> Lang(
        blockComments = C_BLOCK,
        css = true,
    )
    "diff", "patch" -> Lang(diff = true)
    "tex" -> Lang(lineComments = listOf("%"))
    "zig", "nim", "v" -> Lang(
        keywords = words(
            "addrspace align allowzero and anyframe anytype asm async await break " +
                "callconv catch comptime const continue defer else enum errdefer error " +
                "export extern false fn for if inline linksection noalias noinline " +
                "nosuspend null opaque or orelse packed pub resume return linksection " +
                "struct suspend switch test threadlocal true try type undefined union " +
                "unreachable usingnamespace var volatile while proc func var let const " +
                "type object enum tuple if elif else when case of for while return " +
                "break continue defer try except finally raise yield import from include " +
                "module pub mut struct interface match select go spawn"
        ),
        lineComments = C_STYLE_COMMENTS,
        blockComments = C_BLOCK,
    )
    else -> null
}

/** True when [extension] has a highlight language (plain text does not). */
fun hasCodeHighlight(extension: String): Boolean = langFor(extension) != null

/**
 * Merge spans that touch and share a type. Fewer, longer spans draw
 * cheaper in every surface (editor Editable, viewer lines, card preview):
 * thousands of tiny spans were part of the scroll jank on long files.
 */
internal fun mergeAdjacentSpans(spans: List<CodeSpan>): List<CodeSpan> {
    if (spans.size < 2) return spans
    val merged = ArrayList<CodeSpan>(spans.size)
    for (span in spans) {
        val last = merged.lastOrNull()
        if (last != null && last.type == span.type && last.end == span.start) {
            merged[merged.lastIndex] = last.copy(end = span.end)
        } else {
            merged.add(span)
        }
    }
    return merged
}

/**
 * Tokenize [text] for [extension]. Returns spans in order, non-overlapping.
 * Unknown extensions and oversized files return an empty list.
 */
fun highlightCode(text: String, extension: String): List<CodeSpan> {
    if (text.length > MAX_HIGHLIGHT_CHARS) return emptyList()
    val lang = langFor(extension) ?: return emptyList()
    if (lang.diff) return highlightDiff(text)
    if (lang.html) return highlightHtml(text)

    val spans = ArrayList<CodeSpan>()
    val n = text.length
    var i = 0
    var lineStart = true

    fun add(start: Int, end: Int, type: CodeTokenType) {
        if (end > start) spans.add(CodeSpan(start, end, type))
    }

    while (i < n) {
        val c = text[i]

        if (c == '\n') {
            lineStart = true
            i++
            continue
        }
        if (c == ' ' || c == '\t' || c == '\r') {
            i++
            continue
        }

        // block comments first: Lua's --[[ would also match its -- line form
        var consumed = false
        for ((open, close) in lang.blockComments) {
            if (text.startsWith(open, i)) {
                val endIdx = text.indexOf(close, i + open.length)
                val end = if (endIdx < 0) n else endIdx + close.length
                add(i, end, CodeTokenType.COMMENT)
                i = end
                consumed = true
                break
            }
        }
        if (consumed) continue

        for (marker in lang.lineComments) {
            if (text.startsWith(marker, i)) {
                var end = text.indexOf('\n', i)
                if (end < 0) end = n
                add(i, end, CodeTokenType.COMMENT)
                i = end
                consumed = true
                break
            }
        }
        if (consumed) continue

        // C-style preprocessor directive: #include, #define, ...
        if (lang.preprocessor && c == '#' && lineStart) {
            var end = i + 1
            while (end < n && (text[end].isLetterOrDigit() || text[end] == '_')) end++
            add(i, end, CodeTokenType.KEYWORD)
            i = end
            lineStart = false
            continue
        }

        // string, with an optional Python-style prefix (f"...", rb'...')
        val stringStart = stringStartAt(text, i, lang)
        if (stringStart >= 0) {
            val end = scanString(text, stringStart, lang)
            val type = if (lang.stringKeys && nextNonSpaceIs(text, end, ':')) {
                CodeTokenType.KEY
            } else {
                CodeTokenType.STRING
            }
            add(i, end, type)
            i = end
            lineStart = false
            continue
        }

        // annotation / decorator
        if (c == '@' && i + 1 < n && isIdentStart(text[i + 1])) {
            var end = i + 1
            while (end < n && isIdentPart(text[end])) end++
            add(i, end, CodeTokenType.ANNOTATION)
            i = end
            lineStart = false
            continue
        }

        // shell / PHP variable
        if (lang.shellVariables && c == '$' && i + 1 < n &&
            (isIdentStart(text[i + 1]) || text[i + 1] == '{')
        ) {
            var end = i + 1
            if (text[end] == '{') {
                val close = text.indexOf('}', end)
                end = if (close < 0) n else close + 1
            } else {
                while (end < n && isIdentPart(text[end])) end++
            }
            add(i, end, CodeTokenType.BUILTIN)
            i = end
            lineStart = false
            continue
        }

        // number
        if (c.isDigit() || (c == '.' && i + 1 < n && text[i + 1].isDigit())) {
            var end = i
            if (c == '0' && i + 1 < n && text[i + 1] in "xXbBoO") {
                end = i + 2
                while (end < n && (text[end].isLetterOrDigit() || text[end] == '_')) end++
            } else {
                while (end < n &&
                    (text[end].isDigit() || text[end] == '_' || text[end] == '.')
                ) {
                    // stop before a range/member dot that is not part of the number
                    if (text[end] == '.' &&
                        (end + 1 >= n || !text[end + 1].isDigit())
                    ) break
                    end++
                }
                if (end < n && (text[end] == 'e' || text[end] == 'E')) {
                    var exp = end + 1
                    if (exp < n && (text[exp] == '+' || text[exp] == '-')) exp++
                    if (exp < n && text[exp].isDigit()) {
                        while (exp < n && text[exp].isDigit()) exp++
                        end = exp
                    }
                }
                while (end < n && text[end] in "fFdDlLuU") end++
            }
            add(i, end, CodeTokenType.NUMBER)
            i = end
            lineStart = false
            continue
        }

        // identifier
        if (isIdentStart(c)) {
            var end = i
            while (end < n && isIdentPart(text[end])) end++
            val word = text.substring(i, end)
            val lookup = if (lang.caseInsensitiveKeywords) word.uppercase() else word
            val type = when {
                word in lang.constants || lookup in lang.constants ->
                    CodeTokenType.CONSTANT
                word in lang.keywords || lookup in lang.keywords ->
                    CodeTokenType.KEYWORD
                word in lang.builtins -> CodeTokenType.BUILTIN
                lang.keyValue && lineStart &&
                    (nextNonSpaceIs(text, end, ':') || nextNonSpaceIs(text, end, '=')) ->
                    CodeTokenType.KEY
                lang.css && nextNonSpaceIs(text, end, ':') -> CodeTokenType.KEY
                nextNonSpaceIs(text, end, '(') -> CodeTokenType.FUNCTION
                word[0].isUpperCase() -> CodeTokenType.TYPE
                else -> null
            }
            if (type != null) add(i, end, type)
            i = end
            lineStart = false
            continue
        }

        i++
        if (c != ' ' && c != '\t') lineStart = false
    }
    return mergeAdjacentSpans(spans)
}

private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_' || c == '$'
private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'

private fun nextNonSpaceIs(text: String, from: Int, target: Char): Boolean {
    var j = from
    while (j < text.length && (text[j] == ' ' || text[j] == '\t')) j++
    return j < text.length && text[j] == target
}

/**
 * Index of the opening quote at [i], allowing a 1-2 letter prefix
 * (`f"`, `rb'`), or -1 when there is no string here.
 */
private fun stringStartAt(text: String, i: Int, lang: Lang): Int {
    if (text[i] in lang.quotes) {
        // a Rust lifetime ('a) or stray quote is not a char literal unless
        // it closes within a few characters: 'x', '\n', '\u{1F600}'
        if (lang.charLiterals && text[i] == '\'') {
            val close = text.indexOf('\'', i + 1)
            val content = if (close < 0) "" else text.substring(i + 1, close)
            val valid = content.length == 1 && content[0] != '\n' ||
                content.startsWith("\\") && content.length in 2..10 &&
                content.none { it == ' ' || it == '\n' }
            if (!valid) return -1
        }
        return i
    }
    if (lang.tripleQuotes && text[i].isLetter()) {
        var j = i
        while (j < text.length && j < i + 2 && text[j] in "fFrRbBuU") j++
        if (j > i && j < text.length && text[j] in lang.quotes) return j
    }
    return -1
}

/** End index (exclusive) of the string whose opening quote is at [quoteAt]. */
private fun scanString(text: String, quoteAt: Int, lang: Lang): Int {
    val quote = text[quoteAt]
    val n = text.length
    if (lang.tripleQuotes && text.startsWith("$quote$quote$quote", quoteAt)) {
        val close = text.indexOf("$quote$quote$quote", quoteAt + 3)
        return if (close < 0) n else close + 3
    }
    var i = quoteAt + 1
    while (i < n) {
        val c = text[i]
        if (c == '\\' && quote != '`') {
            i += 2
            continue
        }
        if (c == quote) return i + 1
        if (c == '\n' && quote != '`') return i
        i++
    }
    return n
}

private fun highlightDiff(text: String): List<CodeSpan> {
    val spans = ArrayList<CodeSpan>()
    var i = 0
    while (i < text.length) {
        var end = text.indexOf('\n', i)
        if (end < 0) end = text.length
        val type = when {
            text.startsWith("@@", i) -> CodeTokenType.ANNOTATION
            text.startsWith("+", i) && !text.startsWith("+++", i) -> CodeTokenType.ADDED
            text.startsWith("-", i) && !text.startsWith("---", i) -> CodeTokenType.REMOVED
            else -> null
        }
        if (type != null && end > i) spans.add(CodeSpan(i, end, type))
        i = end + 1
    }
    return mergeAdjacentSpans(spans)
}

private fun highlightHtml(text: String): List<CodeSpan> {
    val spans = ArrayList<CodeSpan>()
    val n = text.length
    var i = 0
    while (i < n) {
        when {
            text.startsWith("<!--", i) -> {
                val close = text.indexOf("-->", i + 4)
                val end = if (close < 0) n else close + 3
                spans.add(CodeSpan(i, end, CodeTokenType.COMMENT))
                i = end
            }
            text[i] == '<' && i + 1 < n &&
                (text[i + 1].isLetter() || text[i + 1] == '/' || text[i + 1] == '!') -> {
                var j = i + 1
                if (j < n && text[j] == '/') j++
                val tagStart = j
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '-' || text[j] == '!')) j++
                if (j > tagStart) spans.add(CodeSpan(i, j, CodeTokenType.KEYWORD))
                // attributes until '>'
                while (j < n && text[j] != '>') {
                    val c = text[j]
                    when {
                        c == '"' || c == '\'' -> {
                            val end = scanString(
                                text, j,
                                Lang(quotes = setOf('"', '\'')),
                            )
                            spans.add(CodeSpan(j, end, CodeTokenType.STRING))
                            j = end
                        }
                        isIdentStart(c) -> {
                            var end = j
                            while (end < n &&
                                (isIdentPart(text[end]) || text[end] == '-' || text[end] == ':')
                            ) end++
                            if (nextNonSpaceIs(text, end, '=')) {
                                spans.add(CodeSpan(j, end, CodeTokenType.FUNCTION))
                            }
                            j = end
                        }
                        else -> j++
                    }
                }
                i = if (j < n) j + 1 else n
            }
            else -> i++
        }
    }
    return mergeAdjacentSpans(spans)
}
