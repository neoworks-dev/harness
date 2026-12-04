package dev.neoworks.neo

import dev.neoworks.neo.ui.render.Lang
import dev.neoworks.neo.ui.render.Tok
import dev.neoworks.neo.ui.render.langOf
import dev.neoworks.neo.ui.render.tokenize
import org.junit.Assert.assertEquals
import org.junit.Test

class HighlightTest {
    private fun tokens(code: String, lang: Lang): List<Pair<String, Tok>> =
        tokenize(code, lang).filter { it.third != Tok.Plain }.map { (s, e, t) -> code.substring(s, e) to t }

    @Test
    fun `a shell line marks commands, flags, strings, variables and operators`() {
        assertEquals(
            listOf(
                "git" to Tok.Call, "-C" to Tok.Flag, "\$HOME" to Tok.Variable, "&&" to Tok.Operator,
                "grep" to Tok.Call, "-rn" to Tok.Flag, "\"a b\"" to Tok.Str, "|" to Tok.Operator,
                "head" to Tok.Call, "-5" to Tok.Flag, "# rest" to Tok.Comment,
            ),
            tokens("git -C \$HOME log && grep -rn \"a b\" src | head -5 # rest", Lang.Shell),
        )
    }

    @Test
    fun `an assignment before a command keeps the command a command`() {
        assertEquals(listOf("FOO=1" to Tok.Variable, "make" to Tok.Call), tokens("FOO=1 make all", Lang.Shell))
    }

    @Test
    fun `C-like code marks keywords, calls, types, strings and comments`() {
        assertEquals(
            listOf(
                "val" to Tok.Keyword, "listOf" to Tok.Call, "\"x\"" to Tok.Str, "42" to Tok.Number,
                "// done" to Tok.Comment,
            ),
            tokens("val xs = listOf(\"x\", 42) // done", Lang.CLike),
        )
        assertEquals(listOf("Modifier" to Tok.Type), tokens("Modifier.padding", Lang.CLike))
    }

    @Test
    fun `json keys and values differ`() {
        assertEquals(
            listOf("\"a\"" to Tok.Call, "\"b\"" to Tok.Str, "\"n\"" to Tok.Call, "-1.5" to Tok.Number, "true" to Tok.Keyword),
            tokens("{\"a\": \"b\", \"n\": -1.5, true}", Lang.Json),
        )
    }

    @Test
    fun `languages come from names and file extensions`() {
        assertEquals(Lang.Shell, langOf("bash"))
        assertEquals(Lang.CLike, langOf("/src/app/Main.kt"))
        assertEquals(Lang.Python, langOf("x.py"))
        assertEquals(Lang.Yaml, langOf("Cargo.toml"))
        assertEquals(Lang.None, langOf("README.md"))
        assertEquals(Lang.None, langOf(null))
    }
}
