package erp.harness

/**
 * Leitura de código Kotlin como texto para as regras do harness que o bytecode não alcança. Não é um parser: basta para
 * achar trechos (corpo de lambda, condição de `if`) no estilo do projeto, que o ktlint mantém regular.
 */
object KotlinText {
    private val literal = Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:[^\"\\\\\\n]|\\\\.)*\"|'(?:[^'\\\\\\n]|\\\\.)'")
    private val blockComment = Regex("""/\*[\s\S]*?\*/""")
    private val lineComment = Regex("""//[^\n]*""")

    /** O código sem comentários e com cada texto entre aspas vazio; as quebras de linha ficam, para as linhas baterem. */
    fun code(text: String): String {
        val blank = { match: MatchResult -> match.value.filter { it == '\n' } }
        val noStrings = literal.replace(text.replace("\r\n", "\n")) { "\"\"" + blank(it) }
        return lineComment.replace(blockComment.replace(noStrings, blank), "")
    }

    /** O código de uma [line] sem o conteúdo dos textos, menos a conta dentro de `${…}`, que é código e fica. */
    fun withoutText(line: String): String = quoted.replace(line) { found ->
        template.findAll(found.value).joinToString(" ", "\"", "\"") { withoutText(it.groupValues[1]) }
    }

    private val template = Regex("""\$\{((?:[^{}"]|"(?:\\.|[^"\\])*"|\{[^{}"]*})*)}""")
    private val quoted = Regex("""'(?:[^'\\]|\\.)'|"(?:\\.|[^"\\$]|\$(?!\{)|${template.pattern})*["]""")

    /** Os textos entre aspas de [text] (com as aspas), na ordem. */
    fun literals(text: String): Sequence<MatchResult> = literal.findAll(text)

    /** Os textos entre aspas fora dos comentários (o KDoc cita textos de tela sem que o código os monte). */
    fun codeLiterals(text: String): List<String> = Regex("${literal.pattern}|${blockComment.pattern}|${lineComment.pattern}")
        .findAll(text).map { it.value }.filter { it.startsWith('"') }.toList()

    /** O texto entre o [open] (um `{` ou `(`) em [at] e o fechamento que o equilibra, sem os dois. */
    fun enclosed(code: String, at: Int, open: Char = code[at]): String {
        val close = if (open == '{') '}' else ')'
        var depth = 0
        for (index in at until code.length) {
            when (code[index]) {
                open -> depth++
                close -> if (--depth == 0) return code.substring(at + 1, index)
            }
        }
        return code.substring(at + 1)
    }

    /** Os argumentos de uma chamada, já sem os parênteses dela: a vírgula dentro de outro par não separa. */
    fun arguments(code: String): List<String> {
        var depth = 0
        val commas = code.indices.filter { index ->
            when (code[index]) {
                '(', '{', '[' -> depth++
                ')', '}', ']' -> depth--
            }
            depth == 0 && code[index] == ','
        }
        return (listOf(-1) + commas + code.length).zipWithNext { from, to -> code.substring(from + 1, to).trim() }
            .filter(String::isNotEmpty)
    }

    /** A declaração que começa na linha de [at]: essa linha e as seguintes mais recuadas que ela (o estilo do ktlint). */
    fun declaration(code: String, at: Int): String {
        val lines = code.substring(code.lastIndexOf('\n', at - 1) + 1).lines()
        val indent = lines.first().takeWhile(Char::isWhitespace).length
        val rest = lines.drop(1).takeWhile { it.isBlank() || it.takeWhile(Char::isWhitespace).length > indent }
        return (listOf(lines.first()) + rest).joinToString("\n")
    }

    /** A linha de [code] onde fica a posição [at], aparada. */
    fun lineAt(code: String, at: Int): String =
        code.substring(code.lastIndexOf('\n', at - 1) + 1, code.indexOf('\n', at).takeIf { it >= 0 } ?: code.length).trim()

    /**
     * Cada `if` cuja condição não é só um teste de nulo (`x == null`, `x != null`, `wasNull()`), cada `when` e cada
     * `takeIf`/`takeUnless` que não trata nulo, com a linha onde aparece.
     */
    fun decisions(code: String): List<String> {
        val ifs = Regex("""\bif\s*\(""").findAll(code).filterNot { match ->
            nullCheck.matches(enclosed(code, match.range.last).trim())
        }
        val whens = Regex("""\bwhen\b""").findAll(code)
        val takes = Regex("""\btake(?:If|Unless)\s*\{""").findAll(code).filterNot { match ->
            nullCheck.matches(enclosed(code, match.range.last).trim())
        }
        return (ifs + whens + takes).sortedBy { it.range.first }.map { lineAt(code, it.range.first) }.toList()
    }

    private const val NULL_CHECK = """(?:!?\s*[\w.]*wasNull\(\)|[\w.()"]+\s*[!=]=\s*null)"""

    /** Um teste de nulo, ou vários ligados por `&&`/`||` (duas colunas que juntas formam um valor opcional). */
    private val nullCheck = Regex("""$NULL_CHECK(?:\s*(?:&&|\|\|)\s*$NULL_CHECK)*""")
}
