package erp.harness

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * As regras D1 a D6 do grafo de módulos (docs/plano-modularizacao.md). As dependências vêm dos `project(":…")` do
 * `build.gradle.kts` de cada módulo do settings; o uso vem dos `import erp.*` do código do módulo. `tools/` não é código
 * do produto e fica fora de D2 a D6.
 */
@Tag("architecture")
class ModuleGraphTest {
    private val graph = graph(RepoFiles.root)

    @Test fun platformNeverDependsOnErp() = assertEquals(emptyList<String>(), platformNeverDependsOnErp(graph))

    @Test fun contextsMeetOnlyThroughTheirApi() = assertEquals(emptyList<String>(), contextsMeetOnlyThroughTheirApi(graph))

    @Test fun apiModulesStayPlain() = assertEquals(emptyList<String>(), apiModulesStayPlain(graph))

    @Test fun onlyTheAppDependsOnImplementations() = assertEquals(emptyList<String>(), onlyTheAppDependsOnImplementations(graph))

    @Test fun declaredDependenciesAreTheImportedOnes() = assertEquals(emptyList<String>(), declaredDependenciesAreTheImportedOnes(graph))

    @Test fun everyModuleHoldsCodeOfItsOwnPackages() = assertEquals(emptyList<String>(), everyModuleHoldsCodeOfItsOwnPackages(graph))

    @Test fun contractsHoldOnlyWhatOthersUse() = assertEquals(emptyList<String>(), contractsHoldOnlyWhatOthersUse(graph))

    @Test fun wideContractsSplitByConsumer() = assertEquals(emptyList<String>(), wideContractsSplitByConsumer(graph))

    @Test fun contractsAndFilesStaySmall() = assertEquals(emptyList<String>(), contractsAndFilesStaySmall(graph))

    /** Um projeto Gradle: `path` como `:erp:stock`, a pasta e os projetos que o `build.gradle.kts` dele declara. */
    data class Module(val path: String, val dir: File, val dependencies: Set<String>) {
        val tool get() = path.startsWith(":tools:")
        val api get() = path.endsWith("-api")
        val platformBase get() = path in PLATFORM
        val implementation get() = !tool && !api && !platformBase && path != APP

        /** O contexto do pacote (`erp.stock.api` é `stock`); nulo no `erp:app`, que só monta os outros. */
        val context get() = packageOf(path)?.split('.')?.get(1)
    }

    /** Uma declaração de topo de um `-api`: o nome completo, o código (sem KDoc nem textos) e as outras do `-api` que ele cita. */
    data class Published(val module: Module, val name: String, val code: String, val cites: Set<String>) {
        /** O fato não entra na divisão por consumidor ([wideContractsSplitByConsumer]). */
        val fact get() = plantEvent.containsMatchIn(code)
        val simpleName get() = name.substringAfterLast('.')
    }

    companion object {
        const val APP = ":erp:app"

        /** kernel, persistence e web: a "plataforma" que todo módulo pode usar. */
        val PLATFORM = setOf(":platform:kernel", ":platform:persistence", ":platform:web")
        private val projectDependency = Regex("""project\("(:[^"]+)"\)""")
        private val import = Regex("""^import (erp\.[\w.]+)""", RegexOption.MULTILINE)

        fun graph(root: File): List<Module> = RepoFiles.modules(root).map { dir ->
            val path = ":" + dir.relativeTo(root).invariantSeparatorsPath.replace('/', ':')
            val build = dir.resolve("build.gradle.kts")
            check(build.isFile) { "Módulo sem build.gradle.kts: $dir" }
            Module(path, dir, projectDependency.findAll(build.readText()).map { it.groupValues[1] }.toSet())
        }

        /** Os contextos do produto: todo módulo, menos a plataforma, as ferramentas e o `erp:app`. */
        fun contexts(graph: List<Module>): Set<String> = graph.filterNot { it.tool || it.platformBase }.mapNotNull { it.context }.toSet()

        /** D1. */
        fun platformNeverDependsOnErp(graph: List<Module>): List<String> = graph.filter { it.path.startsWith(":platform:") }
            .flatMap { module -> module.dependencies.filter { it.startsWith(":erp:") }.map { "${module.path} depende de $it" } }

        /** D2: fora a plataforma, um módulo de implementação só alcança outro contexto pelo `-api` dele. */
        fun contextsMeetOnlyThroughTheirApi(graph: List<Module>): List<String> = graph.filter(Module::implementation)
            .flatMap { module ->
                module.dependencies.filterNot { it.endsWith("-api") || it in PLATFORM }.map { "${module.path} depende de $it" }
            }

        /** D3: um `-api` depende só do kernel e de outros `-api`, e não conhece o Spring. */
        fun apiModulesStayPlain(graph: List<Module>): List<String> = graph.filter(Module::api).flatMap { module ->
            val build = module.dir.resolve("build.gradle.kts").readText()
            val spring = "erp.spring" in build || "erp.app" in build
            val springImports = sources(module).filter { "import org.springframework" in it.readText() }
            module.dependencies.filterNot { it.endsWith("-api") || it == ":platform:kernel" }.map { "${module.path} depende de $it" } +
                listOfNotNull("${module.path} aplica Spring no build".takeIf { spring }) +
                springImports.map { "${module.path} importa Spring em ${it.name}" }
        }

        /** D4. */
        fun onlyTheAppDependsOnImplementations(graph: List<Module>): List<String> {
            val implementations = graph.filter(Module::implementation).map(Module::path).toSet()
            return graph.filter { it.path != APP }.flatMap { module ->
                module.dependencies.filter { it in implementations }.map { "${module.path} depende da implementação $it" }
            }
        }

        /**
         * D5: os módulos dos `import erp.*` (main e test) são exatamente os declarados; nem sobra, nem falta. O `erp:app`
         * junta todo módulo de implementação para o Spring achar os beans, mesmo o que nenhum código dele importa (Terceiros).
         */
        fun declaredDependenciesAreTheImportedOnes(graph: List<Module>): List<String> {
            val owners = graph.filterNot(Module::tool)
            val assembled = owners.filter(Module::implementation).map(Module::path).toSet()
            return owners.flatMap { module ->
                val used = sources(module).flatMap { file -> import.findAll(file.readText()).map { it.groupValues[1] } }
                    .map { ownerOf(it, owners) }.toSet() - module.path
                val declared = module.dependencies.filterNot { it.startsWith(":tools:") }.toSet()
                val unused = declared - used - if (module.path == APP) assembled else emptySet()
                (used - declared).map { "${module.path} importa $it sem declarar" } +
                    unused.map { "${module.path} declara $it sem importar" }
            }
        }

        /** D6: todo módulo tem código Kotlin, e só dos pacotes dele; o `erp:app` guarda o que ainda não tem módulo. */
        fun everyModuleHoldsCodeOfItsOwnPackages(graph: List<Module>): List<String> {
            val owners = graph.filterNot(Module::tool)
            return owners.flatMap { module ->
                val files = kotlinFiles(module.dir.resolve("src/main/kotlin"))
                if (files.isEmpty()) return@flatMap listOf("${module.path} sem código em src/main/kotlin")
                files.map { it to RepoFiles.packageOf(it) }.filter { (_, pkg) -> ownerOf(pkg, owners) != module.path }
                    .map { (file, pkg) -> "${module.path} guarda $pkg (${file.name}), que é de ${ownerOf(pkg, owners)}" }
            }
        }

        /**
         * O nome de uma declaração na margem do arquivo; `fun interface` é uma interface, não uma função, e o receptor de uma
         * extensão (`fun OrderStatus.isOpen()`) não é o nome dela.
         */
        private val declaration = Regex(
            """^(?:[a-z]+ )*(?:class|interface|object|typealias|fun|val) (?:<[^>]+> )?(?:[\w.]+(?:<[^(=]+>)?\??\.)?(\w+)""",
            RegexOption.MULTILINE,
        )
        private val plantEvent = Regex("""\)\s*:\s*(?:\w+,\s*)*PlantEvent\b""")

        /**
         * O contrato só guarda o que outro contexto usa (ADR 0047): a declaração de topo de um `-api` que nenhum outro contexto
         * importa, nem alcança por outra que ele importa, mora no módulo dono, e o fato, na `application` dele (ADR 0025). O
         * `erp:app` e os testes não contam como uso.
         */
        fun contractsHoldOnlyWhatOthersUse(graph: List<Module>): List<String> = consumers(graph)
            .filterValues { it.isEmpty() }.keys
            .map { "${it.module.path} publica ${it.simpleName}, que nenhum outro contexto usa" }

        /** Linhas de código, contadas como em [NCLOC_MAX], acima das quais o contrato de mais de um consumidor se divide. */
        const val SHARED_CONTRACT_MAX = 200

        /**
         * O contrato largo se divide por quem o usa, antes do teto (ADR 0047): o `-api` acima de [SHARED_CONTRACT_MAX] linhas
         * que serve a mais de um contexto, ainda que a um deles só por um fato, reprova e diz quais tipos têm um consumidor
         * só, os candidatos a `erp/<contexto>-<consumidor>-api`. O fato não entra nessa lista: fica no contrato comum.
         */
        fun wideContractsSplitByConsumer(graph: List<Module>): List<String> = consumers(graph).entries
            .groupBy { (type, _) -> type.module }
            .filterValues { types -> types.flatMap { it.value }.toSet().size > 1 }
            .map { (module, types) -> Triple(module, mainFiles(module).sumOf { ncloc(it.readText()) }, types) }
            .filter { (_, lines) -> lines > SHARED_CONTRACT_MAX }
            .map { (module, lines, types) ->
                val single = types.filter { (type, contexts) -> contexts.size == 1 && !type.fact }
                    .groupBy({ it.value.single() }, { it.key.simpleName }).toSortedMap()
                "${module.path} tem $lines linhas; com um consumidor só: " +
                    single.map { (context, names) -> "$context (${names.sorted().joinToString(", ")})" }.joinToString("; ")
            }

        /** Os outros contextos que chegam a cada declaração dos `-api`: pelo `import` ou por outra declaração que a cita. */
        private fun consumers(graph: List<Module>): Map<Published, Set<String>> {
            val published = published(graph.filter(Module::api))
            val imported = graph.filterNot(Module::tool).flatMap { module ->
                mainFiles(module).flatMap { file -> import.findAll(file.readText()).mapNotNull { module.context?.to(it.groupValues[1]) } }
            }
            val reached = published.associate { type ->
                val direct = imported.filter { (_, name) -> name == type.name || name.startsWith("${type.name}.") }.map { it.first }
                type.name to (direct - setOfNotNull(type.module.context)).toMutableSet()
            }
            do {
                val grew = published.flatMap { type ->
                    type.cites.map { reached.getValue(it).addAll(reached.getValue(type.name) - setOfNotNull(type.module.context)) }
                }.any { it }
            } while (grew)
            return published.associateWith { reached.getValue(it.name) }
        }

        private fun published(contracts: List<Module>): List<Published> {
            val found = contracts.flatMap { module ->
                mainFiles(module).flatMap { file ->
                    val code = KotlinText.code(file.readText())
                    val imports = import.findAll(code).map { it.groupValues[1] }.associateBy { it.substringAfterLast('.') }
                    val starts = declaration.findAll(code).toList()
                    starts.mapIndexed { index, match ->
                        val body = code.substring(match.range.first, starts.getOrNull(index + 1)?.range?.first ?: code.length)
                        val pkg = RepoFiles.packageOf(file)
                        val cited = Regex("""\w+""").findAll(body).map { imports[it.value] ?: "$pkg.${it.value}" }.toSet()
                        Published(module, "$pkg.${match.groupValues[1]}", body, cited)
                    }
                }
            }
            val names = found.map { it.name }.toSet()
            return found.map { it.copy(cites = it.cites.intersect(names) - it.name) }
        }

        /** Linhas de código, sem brancos nem comentários: um contrato ou arquivo maior que isso pede divisão (ADR 0013). */
        const val NCLOC_MAX = 250

        /**
         * Um contrato largo acopla quem o usa a tudo o que ele publica, e um arquivo longo junta regras que mudam por motivos
         * diferentes. Reprova o módulo `-api` e o arquivo Kotlin de produção acima de [NCLOC_MAX] linhas, contadas como o
         * `scripts/ncloc.py` (e o `max-lines` do front) contam: sem linhas em branco e sem comentários.
         */
        fun contractsAndFilesStaySmall(graph: List<Module>): List<String> = graph.filterNot(Module::tool).flatMap { module ->
            val files = kotlinFiles(module.dir.resolve("src/main/kotlin")).map { it to ncloc(it.readText()) }
            val contract = files.sumOf { it.second }.takeIf { module.api && it > NCLOC_MAX }?.let { "${module.path} tem $it linhas" }
            listOfNotNull(contract) + files.filter { it.second > NCLOC_MAX }.map { (file, lines) -> "${file.name} tem $lines linhas" }
        }

        /** O `ncloc` do `scripts/ncloc.py`: comentário de bloco vira linhas vazias, e linha em branco ou de `//` não conta. */
        fun ncloc(text: String): Int = Regex("""/\*[\s\S]*?\*/""").replace(text) { match -> "\n".repeat(match.value.count { it == '\n' }) }
            .lines().count { it.isNotBlank() && !it.trimStart().startsWith("//") }

        /**
         * O pacote raiz de cada módulo; `null` para o `erp:app`, dono de tudo que nenhum outro módulo tem. O contrato de um
         * consumidor só (`stock-production-api`) é subpacote do contrato do contexto: `erp.stock.api.production`.
         */
        fun packageOf(path: String): String? = when (path) {
            APP -> null
            ":platform:kernel" -> "erp.shared.kernel"
            ":platform:persistence" -> "erp.shared.adapters.persistence"
            ":platform:web" -> "erp.shared.web"
            else -> path.substringAfterLast(':').let { name ->
                val (context, consumer) = name.removeSuffix("-api").let { it.substringBefore('-') to it.substringAfter('-', "") }
                if (name.endsWith("-api")) "erp.$context.api.$consumer".removeSuffix(".") else "erp.$name"
            }
        }

        /** O módulo do pacote mais longo que prefixa o nome; sem nenhum, o `erp:app`. */
        private fun ownerOf(name: String, graph: List<Module>): String = graph
            .mapNotNull { module -> packageOf(module.path)?.takeIf { name == it || name.startsWith("$it.") }?.let { it to module.path } }
            .maxByOrNull { it.first.length }?.second ?: APP

        private fun mainFiles(module: Module) = kotlinFiles(module.dir.resolve("src/main/kotlin"))

        private fun sources(module: Module) = listOf("src/main/kotlin", "src/test/kotlin").flatMap { kotlinFiles(module.dir.resolve(it)) }

        private fun kotlinFiles(dir: File) = dir.walk().filter { it.isFile && it.extension == "kt" }.toList()
    }
}
