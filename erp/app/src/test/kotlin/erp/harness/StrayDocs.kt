package erp.harness

import java.text.Normalizer

/**
 * O KDoc que ficou na declaração errada porque outra entrou entre ele e a dele. Só acusa com prova no próprio texto: a
 * declaração logo abaixo não tem o que o KDoc diz, a seguinte tem e está sem KDoc. A prova é uma destas três:
 * a constante que ele cita entre colchetes; no topo do arquivo, uma palavra dele nos KDocs de dentro da declaração; ou uma
 * palavra dele no controller que vem depois do corpo do pedido.
 */
object StrayDocs {
    private val doc = Regex("""(?m)^( *)(/\*\*(?:(?!\*/)[\s\S])*\*/)\n""")
    private val constant = Regex("""\[([A-Z][A-Z0-9_]+)]""")
    private val camelCase = Regex("""(?<=[a-z])(?=[A-Z])""")
    private val accent = Regex("""\p{M}""")
    private val word = Regex("""[a-z0-9]{4,}""")
    private const val STEM = 5

    /** Os KDocs de [source] que descrevem a declaração seguinte à que está abaixo deles. */
    fun of(source: String): List<String> {
        val text = source.replace("\r\n", "\n")
        return doc.findAll(text).filter { found ->
            val (indent, comment) = found.destructured
            val (own, next) = declarations(text.substring(found.range.last + 1), indent).take(2).toList()
                .takeIf { it.size == 2 } ?: return@filter false
            !next.startsWith("$indent/**") && belongsToNext(comment, own, next, indent.isEmpty())
        }.map { it.groupValues[2] }.toList()
    }

    private fun belongsToNext(comment: String, own: String, next: String, topLevel: Boolean): Boolean {
        val constants = constant.findAll(comment).map { it.groupValues[1] }.toList()
        if (constants.any { it in next } && constants.none { it in own }) return true
        val comparable = topLevel && ("/**" in own || "@RestController" in next)
        val said = words(comment)
        return comparable && said.none { it in words(own) } && said.any { it in words(next) }
    }

    /** As declarações no recuo [indent] a partir do começo de [text], cada uma com o KDoc e as anotações dela. */
    private fun declarations(text: String, indent: String): Sequence<String> = sequence {
        val block = mutableListOf<String>()
        var named = false
        for (line in text.lineSequence().takeWhile { it.isBlank() || it.startsWith(indent) }) {
            val start = line.removePrefix(indent)
            val opens = start.isNotBlank() && !start.first().isWhitespace() && start.first() !in "})"
            if (opens && named) {
                yield(block.joinToString("\n"))
                block.clear()
                named = false
            }
            named = named || (opens && !start.startsWith("@") && !start.startsWith("/*"))
            block += line
        }
        if (named) yield(block.joinToString("\n"))
    }

    /** As palavras de [text] sem acento, caixa nem fim (`correções` e `correção` são a mesma), também as de dentro de um nome. */
    private fun words(text: String): Set<String> =
        accent.replace(Normalizer.normalize(camelCase.replace(text, " "), Normalizer.Form.NFD), "").lowercase()
            .let(word::findAll).map { it.value.take(STEM) }.toSet()
}
