package erp.harness

import java.io.File

/**
 * Os arquivos do repositório que as regras do harness leem. Cada função reprova quando acharia zero arquivos: uma regra
 * que varre uma pasta vazia (caminho errado, módulo movido) passaria calada. A raiz vem de `erp.root`, que o Gradle passa.
 * O parâmetro `root` existe para o teste apontar um repositório de mentira.
 */
object RepoFiles {
    val root: File
        get() = File(checkNotNull(System.getProperty("erp.root")) { "Sem a propriedade erp.root: rode pelo Gradle" })

    /** As pastas dos módulos do `settings.gradle.kts` (`:erp:stock` vira `erp/stock`); sem `include`, só a raiz. */
    fun modules(root: File = this.root): List<File> {
        val settings = root.resolve("settings.gradle.kts").readText()
        val paths = Regex("""include\(([^)]*)\)""").findAll(settings)
            .flatMap { Regex("\"([^\"]+)\"").findAll(it.groupValues[1]) }
            .map { root.resolve(it.groupValues[1].trim(':').replace(':', '/')) }
            .toList()
        return paths.ifEmpty { listOf(root) }
    }

    /** Todo módulo fora de `tools/` tem código Kotlin; um sem nenhum `.kt` é caminho errado, nunca módulo vazio. */
    fun kotlinMain(root: File = this.root): List<File> = modules(root).flatMap { module ->
        val files = kotlinFiles(module.resolve("src/main/kotlin"))
        val tool = module.relativeTo(root).invariantSeparatorsPath.startsWith("tools/")
        check(files.isNotEmpty() || tool) { "Módulo sem .kt em src/main/kotlin: $module" }
        files
    }.also { check(it.isNotEmpty()) { "Nenhum .kt em src/main/kotlin" } }

    fun kotlinTest(root: File = this.root): List<File> = modules(root).flatMap { kotlinFiles(it.resolve("src/test/kotlin")) }
        .also { check(it.isNotEmpty()) { "Nenhum .kt em src/test/kotlin" } }

    /** O caminho dentro de `src/main/resources` de exatamente um módulo. */
    fun resource(path: String, root: File = this.root): File {
        val found = resourcesOf(path, root)
        check(found.size == 1) { "$path deveria estar em um só src/main/resources; achei ${found.size}: $found" }
        return found.single()
    }

    /** O caminho dentro de `src/main/resources` de cada módulo que o tem (`db` fica dividido entre os donos). */
    fun resources(path: String, root: File = this.root): List<File> =
        resourcesOf(path, root).also { check(it.isNotEmpty()) { "$path em nenhum src/main/resources" } }

    private fun resourcesOf(path: String, root: File) = modules(root).map { it.resolve("src/main/resources/$path") }.filter { it.exists() }

    fun doc(path: String): File = root.resolve("docs/$path").also { check(it.exists()) { "Documento ausente: $it" } }

    fun packageOf(file: File): String = checkNotNull(file.useLines { lines -> lines.firstOrNull { it.startsWith("package ") } }) {
        "Sem linha package: $file"
    }.removePrefix("package ").trim()

    private fun kotlinFiles(dir: File) = dir.walk().filter { it.isFile && it.extension == "kt" }.toList()
}
