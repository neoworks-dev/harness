// Syntax highlighting for code, commands and diffs: a small lexer per family of languages
// (shell, C-like, Python-like, JSON, YAML/TOML) that marks keywords, strings, numbers, comments,
// calls, types, variables and flags. One line at a time is enough for a diff; a comment or string
// that spans lines is only marked on its first.
package dev.neoworks.neo.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import dev.neoworks.ui.NeoTheme

enum class Tok { Keyword, Str, Number, Comment, Call, Type, Variable, Flag, Operator, Plain }

@Immutable
data class SyntaxColors(
    val keyword: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val call: Color,
    val type: Color,
    val variable: Color,
    val operator: Color,
)

/**
 * Catppuccin, as its style guide maps the tokens: keywords mauve, strings green, numbers peach,
 * comments overlay 2, calls blue, types yellow, variables maroon, operators sky.
 */
internal val CatppuccinMocha = SyntaxColors(
    keyword = Color(0xFFCBA6F7),
    string = Color(0xFFA6E3A1),
    number = Color(0xFFFAB387),
    comment = Color(0xFF9399B2),
    call = Color(0xFF89B4FA),
    type = Color(0xFFF9E2AF),
    variable = Color(0xFFEBA0AC),
    operator = Color(0xFF89DCEB),
)

internal val CatppuccinLatte = SyntaxColors(
    keyword = Color(0xFF8839EF),
    string = Color(0xFF40A02B),
    number = Color(0xFFFE640B),
    comment = Color(0xFF7C7F93),
    call = Color(0xFF1E66F5),
    type = Color(0xFFDF8E1D),
    variable = Color(0xFFE64553),
    operator = Color(0xFF04A5E5),
)

/** Mocha on a dark canvas, Latte on a light one. */
@Composable
fun syntaxColors(): SyntaxColors =
    if (NeoTheme.colors.canvas.luminance() < 0.5f) CatppuccinMocha else CatppuccinLatte

enum class Lang { Shell, CLike, Python, Json, Yaml, None }

/** The language family of a code block's language name, or of a file by its extension. */
fun langOf(name: String?): Lang {
    val n = name?.lowercase()?.substringAfterLast('.')?.substringAfterLast('/') ?: return Lang.None
    return when (n) {
        "bash", "sh", "shell", "zsh", "fish", "console", "shellscript" -> Lang.Shell
        "kt", "kts", "kotlin", "java", "js", "jsx", "mjs", "cjs", "ts", "tsx", "typescript", "javascript",
        "go", "rs", "rust", "c", "h", "cc", "cpp", "hpp", "cs", "swift", "scala", "dart", "groovy", "gradle",
        "zig", "css", "scss", "php" -> Lang.CLike
        "py", "python", "rb", "ruby", "nix", "r", "pl", "perl", "lua" -> Lang.Python
        "json", "jsonc", "json5" -> Lang.Json
        "yaml", "yml", "toml", "ini", "conf", "env", "properties" -> Lang.Yaml
        else -> Lang.None
    }
}

private val SHELL_KEYWORDS = setOf(
    "if", "then", "else", "elif", "fi", "for", "do", "done", "while", "until", "case", "esac", "in",
    "function", "return", "export", "local", "readonly", "set", "unset", "source", "exit", "time",
)
private val C_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "data", "sealed", "enum", "private", "public", "protected",
    "internal", "override", "open", "abstract", "final", "static", "const", "let", "function", "return", "if", "else",
    "when", "for", "while", "do", "break", "continue", "in", "is", "as", "import", "export", "from", "package", "new",
    "this", "super", "null", "true", "false", "nil", "try", "catch", "finally", "throw", "throws", "async", "await",
    "suspend", "type", "typeof", "instanceof", "void", "default", "switch", "case", "extends", "implements", "struct",
    "impl", "trait", "fn", "mut", "pub", "use", "mod", "match", "where", "func", "go", "defer", "chan", "select",
    "range", "map", "lateinit", "companion", "inline", "operator", "undefined", "readonly", "keyof", "yield", "self",
    "Self", "crate", "loop", "unsafe", "dyn", "ref", "move", "goto", "union", "namespace", "using", "template", "auto",
    "int", "long", "short", "char", "float", "double", "bool", "boolean", "string", "byte", "unsigned", "signed",
)
private val PY_KEYWORDS = setOf(
    "def", "class", "return", "if", "elif", "else", "for", "while", "in", "not", "and", "or", "is", "import", "from",
    "as", "with", "try", "except", "finally", "raise", "pass", "break", "continue", "lambda", "yield", "None", "True",
    "False", "self", "async", "await", "global", "nonlocal", "assert", "del", "end", "do", "then", "module", "require",
    "nil", "true", "false", "let", "rec", "inherit", "local", "function",
)
private val JSON_KEYWORDS = setOf("true", "false", "null")

private val NUMBER = Regex("""0[xX][0-9a-fA-F_]+|\d[\d_]*(?:\.\d+)?(?:[eE][+-]?\d+)?[a-zA-Z]*""")
private val JSON_NUMBER = Regex("-?(?:" + NUMBER.pattern + ")")
private val KEY = Regex("""[\w.-]+""")
private val ANNOTATION = Regex("""@[\w.]+""")
private val WORD = Regex("""[A-Za-z_$][\w$]*""")
private val DQ = Regex(""""(?:\\.|[^"\\])*"?""")
private val SQ = Regex("""'(?:\\.|[^'\\])*'?""")
private val BQ = Regex("""`(?:\\.|[^`\\])*`?""")
private val SH_SQ = Regex("""'[^']*'?""")
private val SH_VAR = Regex("""\$\{[^}]*\}?|\$[A-Za-z_]\w*|\$[0-9@#?*!$-]""")
private val SH_WORD = Regex("""[^\s|&;<>()'"$`]+""")
private val SH_OP = Regex("""&&|\|\||[|;&<>()]+""")

/** [code]'s tokens: (start, end, kind) over the whole text, gaps are plain. */
fun tokenize(code: String, lang: Lang): List<Triple<Int, Int, Tok>> {
    if (lang == Lang.None) return emptyList()
    val out = ArrayList<Triple<Int, Int, Tok>>()
    var i = 0
    // Shell: the first word of a command is the command.
    var command = true
    while (i < code.length) {
        val ch = code[i]
        val prev = if (i == 0) '\n' else code[i - 1]
        fun take(regex: Regex, tok: Tok): Boolean {
            val m = regex.matchAt(code, i) ?: return false
            if (m.value.isEmpty()) return false
            out += Triple(i, i + m.value.length, tok)
            i += m.value.length
            return true
        }
        if (ch == '\n') {
            command = true
            i++
            continue
        }
        if (ch.isWhitespace()) {
            i++
            continue
        }
        when (lang) {
            Lang.Shell -> {
                if (ch == '#' && (prev.isWhitespace() || i == 0)) {
                    val end = code.indexOf('\n', i).let { if (it < 0) code.length else it }
                    out += Triple(i, end, Tok.Comment)
                    i = end
                    continue
                }
                if (ch == '"' && take(DQ, Tok.Str)) { command = false; continue }
                if (ch == '\'' && take(SH_SQ, Tok.Str)) { command = false; continue }
                if (ch == '$' && take(SH_VAR, Tok.Variable)) { command = false; continue }
                if (take(SH_OP, Tok.Operator)) { command = true; continue }
                val m = SH_WORD.matchAt(code, i)
                if (m == null) { i++; continue }
                val word = m.value
                val tok = when {
                    word.startsWith("-") && prev.isWhitespace() -> Tok.Flag
                    word in SHELL_KEYWORDS -> Tok.Keyword
                    command && word.contains('=') && !word.startsWith("=") -> Tok.Variable
                    command -> Tok.Call
                    word.all { it.isDigit() } -> Tok.Number
                    else -> Tok.Plain
                }
                out += Triple(i, i + word.length, tok)
                i += word.length
                // `A=b cmd`: an assignment keeps the next word a command; keywords like `then` too.
                command = tok == Tok.Keyword || (tok == Tok.Variable && command)
            }
            Lang.Json -> {
                if (ch == '"') {
                    val m = DQ.matchAt(code, i)!!
                    val end = i + m.value.length
                    var j = end
                    while (j < code.length && code[j] == ' ') j++
                    out += Triple(i, end, if (j < code.length && code[j] == ':') Tok.Call else Tok.Str)
                    i = end
                    continue
                }
                if ((ch.isDigit() || ch == '-') && take(JSON_NUMBER, Tok.Number)) continue
                val m = WORD.matchAt(code, i)
                if (m != null) {
                    out += Triple(i, i + m.value.length, if (m.value in JSON_KEYWORDS) Tok.Keyword else Tok.Plain)
                    i += m.value.length
                } else i++
            }
            Lang.Yaml -> {
                if (ch == '#' || (ch == ';' && prev == '\n')) {
                    val end = code.indexOf('\n', i).let { if (it < 0) code.length else it }
                    out += Triple(i, end, Tok.Comment)
                    i = end
                    continue
                }
                if (ch == '"' && take(DQ, Tok.Str)) continue
                if (ch == '\'' && take(SQ, Tok.Str)) continue
                if (ch == '[' ) {
                    val end = code.indexOf(']', i)
                    if (end > 0 && code.lastIndexOf('\n', i - 1).let { code.substring(it + 1, i).isBlank() }) {
                        out += Triple(i, end + 1, Tok.Type)
                        i = end + 1
                        continue
                    }
                }
                if (ch.isDigit() && take(NUMBER, Tok.Number)) continue
                val m = KEY.matchAt(code, i)
                if (m != null) {
                    val end = i + m.value.length
                    var j = end
                    while (j < code.length && code[j] == ' ') j++
                    val key = j < code.length && (code[j] == ':' || code[j] == '=')
                    val tok = when {
                        key -> Tok.Call
                        m.value in JSON_KEYWORDS || m.value == "yes" || m.value == "no" -> Tok.Keyword
                        else -> Tok.Plain
                    }
                    out += Triple(i, end, tok)
                    i = end
                } else i++
            }
            Lang.CLike, Lang.Python -> {
                val python = lang == Lang.Python
                if (!python && ch == '/' && code.getOrNull(i + 1) == '/') {
                    val end = code.indexOf('\n', i).let { if (it < 0) code.length else it }
                    out += Triple(i, end, Tok.Comment)
                    i = end
                    continue
                }
                if (!python && ch == '/' && code.getOrNull(i + 1) == '*') {
                    val end = code.indexOf("*/", i + 2).let { if (it < 0) code.length else it + 2 }
                    out += Triple(i, end, Tok.Comment)
                    i = end
                    continue
                }
                // A line that continues a block comment: `* …` or `*/`.
                if (!python && ch == '*' && code.substring(code.lastIndexOf('\n', i - 1) + 1, i).isBlank() &&
                    (code.getOrNull(i + 1) == ' ' || code.getOrNull(i + 1) == '/' || i + 1 == code.length)
                ) {
                    val end = code.indexOf('\n', i).let { if (it < 0) code.length else it }
                    out += Triple(i, end, Tok.Comment)
                    i = end
                    continue
                }
                if (python && ch == '#') {
                    val end = code.indexOf('\n', i).let { if (it < 0) code.length else it }
                    out += Triple(i, end, Tok.Comment)
                    i = end
                    continue
                }
                if (ch == '"' && take(DQ, Tok.Str)) continue
                if (ch == '\'' && take(SQ, Tok.Str)) continue
                if (ch == '`' && take(BQ, Tok.Str)) continue
                if (ch == '@' && take(ANNOTATION, Tok.Type)) continue
                if (ch.isDigit() && take(NUMBER, Tok.Number)) continue
                val m = WORD.matchAt(code, i)
                if (m == null) { i++; continue }
                val word = m.value
                val end = i + word.length
                val keywords = if (python) PY_KEYWORDS else C_KEYWORDS
                val tok = when {
                    word in keywords -> Tok.Keyword
                    code.getOrNull(end) == '(' -> if (word[0].isUpperCase()) Tok.Type else Tok.Call
                    word[0].isUpperCase() && word.any { it.isLowerCase() } -> Tok.Type
                    else -> Tok.Plain
                }
                out += Triple(i, end, tok)
                i = end
            }
            Lang.None -> i++
        }
    }
    return out
}

/** [code] with its tokens colored. */
fun highlight(code: String, lang: Lang, colors: SyntaxColors): AnnotatedString {
    val tokens = tokenize(code, lang)
    if (tokens.isEmpty()) return AnnotatedString(code)
    return buildAnnotatedString {
        var at = 0
        for ((start, end, tok) in tokens) {
            if (start > at) append(code, at, start)
            val color = when (tok) {
                Tok.Keyword -> colors.keyword
                Tok.Str -> colors.string
                Tok.Number -> colors.number
                Tok.Comment -> colors.comment
                Tok.Call -> colors.call
                Tok.Type -> colors.type
                Tok.Variable -> colors.variable
                Tok.Flag, Tok.Operator -> colors.operator
                Tok.Plain -> null
            }
            if (color == null) {
                append(code, start, end)
            } else {
                withStyle(SpanStyle(color = color, fontStyle = if (tok == Tok.Comment) FontStyle.Italic else null)) {
                    append(code, start, end)
                }
            }
            at = end
        }
        if (at < code.length) append(code, at, code.length)
    }
}
