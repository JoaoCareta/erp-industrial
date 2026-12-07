package erp.harness

import java.io.File

/**
 * Casos que as regras novas do harness já acusavam quando nasceram (`harness/known-deviations.txt`, uma linha
 * `<regra>|<caso>`). Cada correção tira a sua linha; uma linha que a regra não acusa mais também reprova, para a lista só
 * encolher. O plano da volta ao 10/10 apaga o arquivo e este objeto antes do PR: a lista nunca chega ao master.
 */
object KnownDeviations {
    private fun file(root: File) = root.resolve("harness/known-deviations.txt")

    fun of(rule: String, root: File = RepoFiles.root): Set<String> = file(root).takeIf { it.isFile }?.readLines().orEmpty()
        .filter { it.startsWith("$rule|") }.map { it.substringAfter('|') }.toSet()

    /**
     * O que [rule] acusou fora da lista, mais as linhas da lista que ela já não acusa. Quando há diferença, tudo o que a
     * regra acusou fica em `build/known-deviations/<regra>.txt`, já no formato da lista.
     */
    fun unexpected(rule: String, violations: List<String>, root: File = RepoFiles.root): List<String> {
        val known = of(rule, root)
        val unexpected = violations.filterNot { it in known } + (known - violations.toSet()).map { "corrigido, tire da lista: $rule|$it" }
        if (unexpected.isNotEmpty()) {
            File("build/known-deviations").apply {
                mkdirs()
            }.resolve("$rule.txt").writeText(violations.distinct().joinToString("") { "$rule|$it\n" })
        }
        return unexpected
    }

    /**
     * Para as regras medidas na integração, que cada classe de teste vê só em parte: o que [rule] acusou fora da lista. Tudo
     * o que ela acusou se acumula em `build/known-deviations/<regra>.txt`, já no formato da lista.
     */
    fun unlisted(rule: String, violations: List<String>, root: File = RepoFiles.root): List<String> {
        if (violations.isEmpty()) return emptyList()
        val seen = File("build/known-deviations").apply { mkdirs() }.resolve("$rule.txt")
        val lines = (seen.takeIf { it.isFile }?.readLines().orEmpty() + violations.map { "$rule|$it" }).distinct().sorted()
        seen.writeText(lines.joinToString("") { "$it\n" })
        val known = of(rule, root)
        return violations.filterNot { it in known }
    }
}
