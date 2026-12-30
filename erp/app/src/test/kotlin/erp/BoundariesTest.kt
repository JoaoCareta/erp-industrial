package erp

import com.tngtech.archunit.core.domain.Dependency
import com.tngtech.archunit.core.domain.JavaAccess
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaCodeUnit
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.ConditionEvents
import com.tngtech.archunit.lang.SimpleConditionEvent
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import erp.access.api.AuditedOperation
import erp.access.api.Authorizer
import erp.access.api.Correction
import erp.access.api.PersonScopes
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.access.application.AdministrationGate
import erp.access.application.AuthorizationService
import erp.access.domain.AuditAction
import erp.access.domain.PermissionCatalog
import erp.dashboard.application.ReportGate
import erp.harness.KotlinText
import erp.harness.LoopCalls
import erp.harness.ModuleGraphTest
import erp.harness.RepoFiles
import erp.harness.StrayDocs
import erp.plant.api.ScheduleRegistry
import erp.plant.api.SectorRegistry
import erp.shared.kernel.Keyed
import erp.shared.web.PUBLIC_ROUTES
import erp.shared.web.PublicRoute
import erp.shared.web.SignedInRoute
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.io.File

/**
 * Regras da arquitetura: cada contexto tem `api` (linguagem publicada), `domain`, `application` (casos de uso e portas) e
 * `adapters` (web e persistência). Outro contexto só enxerga a `api`; o domínio não conhece framework nem adaptadores.
 * Cada regra é uma função que devolve as violações; o `HarnessSelfTest` prova que cada uma reprova um exemplo ruim.
 */
@Tag("architecture")
class BoundariesTest {
    private val classes = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("erp")

    @Test fun contextsSeeEachOtherOnlyThroughTheirApi() {
        assertEquals(emptyList<String>(), contextsSeeEachOtherOnlyThroughTheirApi(classes))
    }

    @Test fun contextsHaveNoCycles() {
        assertEquals(emptyList<String>(), contextsHaveNoCycles(classes))
    }

    @Test fun layersPointInward() {
        assertEquals(emptyList<String>(), layersPointInward(classes))
    }

    @Test fun transactionsBelongToUseCases() {
        assertEquals(emptyList<String>(), transactionsBelongToUseCases(classes))
    }

    @Test fun sqlStaysInPersistenceAdapters() {
        assertEquals(emptyList<String>(), sqlStaysInPersistenceAdapters(classes))
    }

    @Test fun httpStaysInWebAdapters() {
        assertEquals(emptyList<String>(), httpStaysInWebAdapters(classes))
    }

    @Test fun enumsCarryAStableKey() {
        assertEquals(emptyList<String>(), enumsCarryAStableKey(classes))
    }

    @Test fun auditedKeysBelongToOneContext() {
        assertTrue(auditedKeys(classes).size > 20)
        assertEquals(emptyList<String>(), auditedKeysBelongToOneContext(classes))
    }

    @Test fun routesReceiveEnumKeysAsText() {
        assertEquals(emptyList<String>(), routesReceiveEnumKeysAsText(classes))
    }

    @Test fun panelReadsWaitForASlot() {
        assertEquals(emptyList<String>(), panelReadsWaitForASlot(classes))
    }

    @Test fun panelControllersReadThroughServices() {
        assertEquals(emptyList<String>(), panelControllersReadThroughServices(classes))
    }

    @Test fun administrationCommandsCloseThroughTheGate() {
        assertEquals(emptyList<String>(), administrationCommandsCloseThroughTheGate(classes))
    }

    @Test fun onlyTheGatePublishesAccessFacts() {
        assertEquals(emptyList<String>(), onlyTheGatePublishesAccessFacts(classes))
    }

    @Test fun onlyTheAccessWritesTheFactory() {
        assertEquals(emptyList<String>(), onlyTheAccessWritesTheFactory(classes))
    }

    @Test fun everyRouteDeclaresItsAuthorization() {
        assertTrue(handlers(classes).size > 50)
        assertEquals(emptyList<String>(), everyRouteDeclaresItsAuthorization(classes))
    }

    @Test fun unitRoutesDeclareTheirModule() {
        assertEquals(emptyList<String>(), unitRoutesDeclareTheirModule(classes))
    }

    @Test fun plantTravelsAsPlantId() = assertEquals(emptyList<String>(), plantTravelsAsPlantId(RepoFiles.kotlinMain()))

    @Test fun screenTextStaysOutOfTheBack() = assertEquals(
        emptyList<String>(),
        screenTextStaysOutOfTheBack(RepoFiles.kotlinMain()),
    )

    @Test fun moneyTravelsTypedInContracts() = assertEquals(
        emptyList<String>(),
        moneyTravelsTypedInContracts(RepoFiles.kotlinMain()),
    )

    @Test fun decimalsTravelTypedInContracts() = assertEquals(
        emptyList<String>(),
        decimalsTravelTypedInContracts(RepoFiles.kotlinMain()),
    )

    @Test fun lintIsNeverSilenced() = assertEquals(
        emptyList<String>(),
        lintIsNeverSilenced(RepoFiles.kotlinMain() + RepoFiles.kotlinTest()),
    )

    @Test fun docsSitOnTheirDeclaration() = assertEquals(
        emptyList<String>(),
        docsSitOnTheirDeclaration(RepoFiles.kotlinMain() + RepoFiles.kotlinTest()),
    )

    @Test fun moneyIsRoundedInTheKernel() = assertEquals(emptyList<String>(), moneyIsRoundedInTheKernel(RepoFiles.kotlinMain()))

    @Test fun moneyTextLivesInTheKernel() {
        assertEquals(emptyList<String>(), moneyTextLivesInTheKernel(RepoFiles.kotlinMain()))
    }

    @Test fun noNotNullAssertion() {
        assertEquals(emptyList<String>(), noNotNullAssertion(RepoFiles.kotlinMain() + RepoFiles.kotlinTest()))
    }

    @Test fun springFreeTestsAreTagged() {
        assertEquals(emptyList<String>(), springFreeTestsAreTagged(RepoFiles.kotlinTest()))
    }

    @Test fun batchesUseInChunk() = assertEquals(emptyList<String>(), batchesUseInChunk(RepoFiles.kotlinMain()))

    @Test fun noQueryInALoop() = assertEquals(emptyList<String>(), noQueryInALoop(classes))

    @Test fun mappersOnlyReadColumns() = assertEquals(emptyList<String>(), mappersOnlyReadColumns(RepoFiles.kotlinMain()))

    @Test fun sqlNumbersHaveNames() = assertEquals(emptyList<String>(), sqlNumbersHaveNames(RepoFiles.kotlinMain()))

    @Test fun controllersOnlyConvert() = assertEquals(emptyList<String>(), controllersOnlyConvert(RepoFiles.kotlinMain()))

    @Test fun debitsHaveACeiling() = assertEquals(emptyList<String>(), debitsHaveACeiling(RepoFiles.kotlinMain()))

    @Test fun onlyTheLedgerMovesTheBalance() = assertEquals(emptyList<String>(), onlyTheLedgerMovesTheBalance(RepoFiles.kotlinMain()))

    @Test fun partTotalsHaveOneWriter() = assertEquals(emptyList<String>(), partTotalsHaveOneWriter(RepoFiles.kotlinMain()))

    @Test fun refusalsAreBornInTheDomain() = assertEquals(emptyList<String>(), refusalsAreBornInTheDomain(RepoFiles.kotlinMain()))

    @Test fun kernelHelpersAreReused() = assertEquals(emptyList<String>(), kernelHelpersAreReused(RepoFiles.kotlinMain()))

    @Test fun balancesAreCountedInTheDomain() = assertEquals(emptyList<String>(), balancesAreCountedInTheDomain(RepoFiles.kotlinMain()))

    @Test fun contractMethodsServeOtherContexts() = assertEquals(emptyList<String>(), contractMethodsServeOtherContexts(classes))

    /** Os dois arquivos exatos: se o tipo mudar de nome, a regra acusa em vez de passar calada. */
    @Test fun onlyOrderProgressBuildsTheOrderInWork() =
        assertEquals(listOf("OrderInWork.kt", "OrderProgress.kt"), buildersOfTheOrderInWork(RepoFiles.kotlinMain()))

    @Test fun theOrderHasOnlyWhatItsRowKeeps() = assertEquals(emptyList<String>(), theOrderHasOnlyWhatItsRowKeeps(RepoFiles.kotlinMain()))

    companion object {
        /** Saem dos módulos do `settings.gradle.kts`: o contexto novo entra nas regras sem passar por uma lista. */
        private val contexts = ModuleGraphTest.contexts(ModuleGraphTest.graph(RepoFiles.root))

        private fun JavaClass.context() = packageName.split('.').getOrNull(1)?.takeIf { it in contexts }

        private fun JavaClass.layer() = packageName.split('.').getOrNull(2)

        private fun ArchRule.violations(classes: JavaClasses): List<String> = evaluate(classes).failureReport.details

        fun contextsSeeEachOtherOnlyThroughTheirApi(classes: JavaClasses): List<String> =
            classes().should(object : ArchCondition<JavaClass>("depender de outro contexto somente pela api") {
                override fun check(item: JavaClass, events: ConditionEvents) {
                    val origin = item.context() ?: return
                    item.directDependenciesFromSelf.forEach { dependency: Dependency ->
                        val target = dependency.targetClass
                        val other = target.context()
                        if (other != null && other != origin && target.layer() != "api") {
                            events.add(SimpleConditionEvent.violated(dependency, dependency.description))
                        }
                    }
                }
            }).violations(classes)

        fun contextsHaveNoCycles(classes: JavaClasses): List<String> =
            slices().matching("erp.(*)..").should().beFreeOfCycles().violations(classes)

        fun layersPointInward(classes: JavaClasses): List<String> = listOf(
            noClasses().that().resideInAPackage("erp.*.domain..").should().dependOnClassesThat()
                .resideInAnyPackage(
                    "org.springframework..",
                    "java.sql..",
                    "erp.*.application..",
                    "erp.*.adapters..",
                    "tools.jackson..",
                    "com.fasterxml..",
                    "javax.imageio..",
                    "jakarta..",
                ),
            noClasses().that().resideInAPackage("erp.*.application..").should().dependOnClassesThat()
                .resideInAnyPackage("erp.*.adapters..", "org.springframework.jdbc..", "org.springframework.web..", "jakarta.servlet.."),
            noClasses().that().resideInAPackage("erp.*.api..").should().dependOnClassesThat()
                .resideInAnyPackage("erp.*.application..", "erp.*.adapters..", "org.springframework.."),
        ).flatMap { it.violations(classes) }

        fun transactionsBelongToUseCases(classes: JavaClasses): List<String> = listOf(
            noClasses().that().resideOutsideOfPackage("erp.*.application..").should().beAnnotatedWith(Transactional::class.java),
            methods().that().areAnnotatedWith(Transactional::class.java).should().beDeclaredInClassesThat()
                .resideInAPackage("erp.*.application.."),
        ).flatMap { it.violations(classes) }

        fun sqlStaysInPersistenceAdapters(classes: JavaClasses): List<String> =
            noClasses().that().resideOutsideOfPackage("erp.*.adapters.persistence..").should().dependOnClassesThat()
                .resideInAPackage("org.springframework.jdbc..").violations(classes)

        fun httpStaysInWebAdapters(classes: JavaClasses): List<String> = listOf(
            classes().that().areAnnotatedWith(RestController::class.java).should()
                .resideInAnyPackage("erp.*.adapters.web..", "erp.shared.web.."),
            noClasses().should().dependOnClassesThat().haveFullyQualifiedName(
                "org.springframework.web.server.ResponseStatusException",
            ),
            noClasses().that().resideOutsideOfPackages("erp.*.adapters.web..", "erp.shared.web..", "erp.access.adapters..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework.security.."),
        ).flatMap { it.violations(classes) }

        /** Enums trafegam pela chave: o nome Kotlin em maiúsculas nunca chega ao JSON, às rotas ou ao banco (glossário). */
        fun enumsCarryAStableKey(classes: JavaClasses): List<String> =
            classes().that().areEnums().should().implement(Keyed::class.java).violations(classes)

        /** Cada operação auditada, com o contexto do enum que a declara e a chave gravada na auditoria. */
        fun auditedKeys(classes: JavaClasses): List<Pair<String?, String>> = classes.keysOf(AuditedOperation::class.java)

        /**
         * A chave da operação auditada começa pelo contexto que a declara, e nenhuma se repete, nem com as das correções
         * ([Correction]) e as do Acesso ([AuditAction]), que vão para a mesma coluna: dois contextos nunca gravam a mesma
         * chave. Só um enum implementa [AuditedOperation]: fora dele, a chave escaparia desta conferência.
         */
        fun auditedKeysBelongToOneContext(classes: JavaClasses): List<String> {
            val operations = auditedKeys(classes)
            val misplaced = operations.filter { (context, key) -> key.substringBefore('.') != context }
                .map { (context, key) -> "$key declarada em $context" }
            val loose = classes.filter { it.isAssignableTo(AuditedOperation::class.java) && !it.isEnum && !it.isInterface }
                .map { "${it.name} não é enum" }
            val recorded = (operations + classes.keysOf(Correction::class.java) + classes.keysOf(AuditAction::class.java))
                .groupBy { it.second }
            return misplaced + loose + recorded.filterValues { it.size > 1 }.keys.map { "$it repetida" }
        }

        private fun JavaClasses.keysOf(type: Class<out Keyed>) = filter { it.isEnum && it.isAssignableTo(type) }
            .flatMap { found -> found.reflect().enumConstants.map { found.context() to (it as Keyed).key } }

        /** A conversão do Spring aceita também o nome da constante (`PART`): a rota recebe o texto e chama o `parse` do enum. */
        fun routesReceiveEnumKeysAsText(classes: JavaClasses): List<String> =
            classes.filter { it.isAnnotatedWith(RestController::class.java) }.flatMap { it.methods }
                .filter { method -> method.rawParameterTypes.any { it.isEnum } }.map { it.fullName }

        /** O serviço do Painel que lê outro contexto passa pelo [ReportGate]: fora dele, a leitura toma conexão sem vaga. */
        fun panelReadsWaitForASlot(classes: JavaClasses): List<String> = classes
            .filter { it.packageName == "erp.dashboard.application" && it.isAnnotatedWith(Service::class.java) }
            .filter { service ->
                val targets = service.directDependenciesFromSelf.map { it.targetClass }
                targets.any { it.context() !in setOf(null, "dashboard") } && targets.none { it.isEquivalentTo(ReportGate::class.java) }
            }.map { it.simpleName }

        /**
         * O controller do Painel não chama a porta de outro contexto: quem lê é um serviço, que espera a vaga de leitura
         * ([panelReadsWaitForASlot]).
         */
        fun panelControllersReadThroughServices(classes: JavaClasses): List<String> = classes
            .filter { it.packageName == "erp.dashboard.adapters.web" && it.isAnnotatedWith(RestController::class.java) }
            .flatMap { it.methodCallsFromSelf + it.methodReferencesFromSelf }
            .filter { it.targetOwner.isInterface && it.targetOwner.context() !in setOf(null, "dashboard") }
            .map { "${it.originOwner.simpleName} chama ${it.targetOwner.simpleName}" }.distinct()

        /**
         * Todo comando da administração termina em `AdministrationGate.done`, que audita a ação e publica o fato juntos:
         * esquecer o fato num comando novo exigiria esquecer também a auditoria, e este teste falha antes.
         */
        fun administrationCommandsCloseThroughTheGate(classes: JavaClasses): List<String> {
            val services = classes.filter { it.packageName == "erp.access.application" && it.simpleName.endsWith("AdministrationService") }
            val commands = services.flatMap { service ->
                service.methods.filter { method ->
                    method.isAnnotatedWith(Transactional::class.java) && !method.getAnnotationOfType(Transactional::class.java).readOnly
                }
            }
            val few = if (commands.size < services.size) listOf("${services.size} serviços e só ${commands.size} comandos") else emptyList()
            return few + commands.filterNot { reachesDone(it) }.map { it.fullName }
        }

        private fun reachesDone(method: JavaMethod, seen: MutableSet<JavaMethod> = mutableSetOf()): Boolean = seen.add(method) &&
            method.methodCallsFromSelf.any { call ->
                if (call.targetOwner.isEquivalentTo(AdministrationGate::class.java)) {
                    call.name.substringBefore('-') == "done" // `PlantId` é value class: o nome JVM leva um sufixo.
                } else {
                    call.targetOwner == method.owner && call.target.resolveMember().map { reachesDone(it, seen) }.orElse(false)
                }
            }

        /** Na administração de acesso, só o portão publica fatos: um comando que publicasse à mão poderia esquecer a auditoria. */
        fun onlyTheGatePublishesAccessFacts(classes: JavaClasses): List<String> =
            classes.filter { it.packageName.startsWith("erp.access") && !it.isEquivalentTo(AdministrationGate::class.java) }
                .flatMap { it.methodCallsFromSelf }
                .filter { it.targetOwner.isAssignableTo(ApplicationEventPublisher::class.java) }
                .map { it.originOwner.simpleName }.distinct()

        /**
         * O cadastro da Fábrica se grava pelo comando do Acesso, que trava o grupo, exige o administrador, confere o uso e
         * audita (ADR 0049). Os outros contextos leem setor e horário pelas portas de leitura da `plant-api`.
         */
        fun onlyTheAccessWritesTheFactory(classes: JavaClasses): List<String> =
            noClasses().that().resideOutsideOfPackages("erp.access..", "erp.plant..").should().dependOnClassesThat()
                .belongToAnyOf(SectorRegistry::class.java, ScheduleRegistry::class.java).violations(classes)

        private fun handlers(classes: JavaClasses) = classes.filter { it.isAnnotatedWith(RestController::class.java) }
            .flatMap { it.methods }
            .filter { method -> routeAnnotations.any { method.isAnnotatedWith(it) } }

        /**
         * Toda rota declara a autorização: `@RequiresAction`, uma verificação que nega ([refusing]) alcançável a partir do
         * handler (no controller ou no serviço), `@SignedInRoute` (só a própria conta) ou `@PublicRoute`. Sem nada disso, o
         * interceptador deixa passar qualquer token válido. As rotas públicas são exatamente as do `permitAll`.
         */
        fun everyRouteDeclaresItsAuthorization(classes: JavaClasses): List<String> {
            val handlers = handlers(classes)
            val open = handlers.filterNot { method ->
                method.isAnnotatedWith(RequiresAction::class.java) || method.isAnnotatedWith(PublicRoute::class.java) ||
                    method.isAnnotatedWith(SignedInRoute::class.java) || authorizes(method)
            }
            val public = handlers.filter { it.isAnnotatedWith(PublicRoute::class.java) }.map { method ->
                method.getAnnotationOfType(GetMapping::class.java).value.single()
            }.sorted()
            val permitAll = if (public ==
                PUBLIC_ROUTES.sorted()
            ) {
                emptyList()
            } else {
                listOf("rotas públicas $public; permitAll $PUBLIC_ROUTES")
            }
            return open.map { it.fullName } + permitAll
        }

        /**
         * Rota de unidade sem `@ScopedProjection` fica num controller que declara o módulo com `@UnitRoutes`: é por ele que o
         * `UnitProjectionGuard` exige o módulo inteiro da conta gerenciada. O módulo existe no catálogo de permissões.
         */
        fun unitRoutesDeclareTheirModule(classes: JavaClasses): List<String> {
            val unmarked = classes.filter { it.isAnnotatedWith(RestController::class.java) && !it.isAnnotatedWith(UnitRoutes::class.java) }
                .flatMap { it.methods }
                .filter { method -> !method.isAnnotatedWith(ScopedProjection::class.java) && path(method).startsWith("/api/units/") }
                .map { it.fullName }
            val modules = PermissionCatalog.modules.map { it.id }.toSet()
            return unmarked + UnitModule.entries.filter { it != UnitModule.ADMINISTRATION && it.key !in modules }.map { "módulo $it" }
        }

        private fun path(method: JavaMethod): String {
            val reflected = method.reflect() as? java.lang.reflect.Method ?: return ""
            val route = AnnotatedElementUtils.findMergedAnnotation(reflected, RequestMapping::class.java) ?: return ""
            val base = AnnotatedElementUtils.findMergedAnnotation(reflected.declaringClass, RequestMapping::class.java)?.path?.firstOrNull()
            return base.orEmpty() + route.path.firstOrNull().orEmpty()
        }

        private val routeAnnotations = listOf(
            GetMapping::class.java,
            PostMapping::class.java,
            PutMapping::class.java,
            PatchMapping::class.java,
            DeleteMapping::class.java,
            RequestMapping::class.java,
        )

        private val authorizers = listOf(Authorizer::class.java, PersonScopes::class.java, AuthorizationService::class.java)

        /** As verificações que negam a ação. `managed`, `availableScope` e `scopeOf` só informam o alcance, que pode ser nenhum. */
        private val refusing = setOf(
            "require",
            "scope",
            "unitScope",
            "requireAdministrator",
            "requireAdmin",
            "requireGroup",
            "requireWholeRecords",
        )

        /** Segue também as referências: o corpo de uma lambda do Kotlin é um método à parte, que a chamada só referencia. */
        private fun authorizes(method: JavaCodeUnit, seen: MutableSet<JavaCodeUnit> = mutableSetOf()): Boolean = seen.add(method) &&
            (method.methodCallsFromSelf + method.methodReferencesFromSelf).any { access ->
                val owner = access.targetOwner
                if (authorizers.any { owner.isAssignableTo(it) }) {
                    access.name.substringBefore('-') in refusing // `PlantId` é value class: o nome JVM leva um sufixo.
                } else {
                    owner.packageName.startsWith("erp.") && access.target.resolveMember().map { authorizes(it, seen) }.orElse(false)
                }
            }

        private fun lines(files: List<File>, pattern: Regex) = files.flatMap { file ->
            file.readLines().withIndex().filter { pattern.containsMatchIn(it.value) }.map { "${file.name}:${it.index + 1}" }
        }

        /**
         * A fábrica trafega como `PlantId`: o texto só existe no `@PathVariable` do adaptador web e no parâmetro do SQL. O
         * mesmo vale para o id dos tipos que representam uma fábrica (`PlantUnit`, `WorkUnit`) e para quem age: o `Actor`
         * chega inteiro, nunca desmontado num parâmetro `actor: String`.
         */
        fun plantTravelsAsPlantId(files: List<File>): List<String> = lines(files, Regex("""(?<!@PathVariable )\bplant: String\b""")) +
            files.flatMap { file ->
                val text = file.readText()
                plantTypes.findAll(text).map { "${file.name}: ${it.groupValues[1]}.id é String" } +
                    cases(listOf(file), Regex("""(?<!val |var )\bactor: String\b"""))
            }

        /**
         * Texto de tela (`R$`, percentual, rótulo como `" (Removido)"` ou `"Concluído"`, caminho de tela com ` › `, lista juntada
         * com `", "`) não é montado em `domain` nem em `application` de um contexto: sai pelo `Shown`/`ValueJson` do kernel e
         * da web, ou pelo front. Um teto citado numa mensagem vem do kernel (`Caps`), que escreve o valor. O rótulo de um campo mostrado é um
         * `Shown.Label`, nunca um texto fixo embrulhado em `Shown.Plain`.
         */
        fun screenTextStaysOutOfTheBack(files: List<File>): List<String> {
            val core = files.filter { contextCore.matches(RepoFiles.packageOf(it)) }
            return core.flatMap { file ->
                KotlinText.codeLiterals(file.readText()).filter { screenText.containsMatchIn(it) }.map { "${file.name}: $it" }
            }.distinct() + cases(core, fixedPlainText) + cases(core, joinedList)
        }

        private val fixedPlainText = Regex("""\bPlain\(\s*["]""")

        private val joinedList = Regex("""\bjoinToString\(\s*["], ["]""")

        private val contextCore = Regex("""erp\.\w+\.(domain|application)""")
        private val screenText = Regex("""R\$|[\d}]%|\(Removido\)|^"Concluído"$| › """)

        private val plantTypes = Regex("""class (PlantUnit|WorkUnit)\(\s*val id: String\b""")

        /**
         * Nos contratos (`-api`), dinheiro e taxa trafegam com tipo do kernel (`Money`, pontos-base com nome): um campo ou
         * parâmetro de dinheiro (`total`, `price`, `cost`, `amount`, `rate`, `value` e as taxas de canal), ou o retorno de
         * uma função de dinheiro (`referencePrice()`), não é `String`, `BigDecimal`, `Long` nem `Double`. Em `application` e no
         * `domain` de um contexto, o dinheiro de uma resposta ou de um tipo do domínio é `Money`, que sai no JSON como texto
         * com duas casas, nunca `String`. Ficam de fora o texto digitado, o corpo de requisição (`@RequestBody`) que chega cru
         * ao domínio para o `moneyText` validar, e, no domínio, o custo unitário com mais casas da conta intermediária
         * (`BigDecimal`, ADR 0008); no contrato ele é `UnitCost` ([decimalsTravelTypedInContracts]).
         */
        fun moneyTravelsTypedInContracts(files: List<File>): List<String> {
            val contracts = contractsIn(files)
            val core = (files - contracts.toSet()).filter { contextCore.matches(RepoFiles.packageOf(it)) }
            val bodies = files.flatMap { file -> requestBody.findAll(file.readText()).map { it.groupValues[1] } }.toSet()
            return cases(contracts, untypedMoney) + cases(contracts, untypedMoneyResult) + core.flatMap { moneyAsTextIn(it, bodies) }
        }

        /** As linhas de [file] com dinheiro em texto, fora do construtor de um corpo de requisição ([bodies]). */
        private fun moneyAsTextIn(file: File, bodies: Set<String>): List<String> {
            val text = bodies.fold(file.readText()) { text, body -> text.replace(Regex("""\bclass $body\([^)]*\)"""), "") }
            return text.lines().filter { moneyAsText.containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" }
        }

        private val requestBody = Regex("""@RequestBody\s+\w+\s*:\s*(\w+)""")

        private val untypedMoneyResult = Regex(
            """\bfun\s+\w*(?:[pP]rice|[cC]ost|[tT]otal|[aA]mount|[vV]alue)\s*\([^)]*\)\s*:\s*(?:String|BigDecimal|Long|Double)\b""",
        )

        private val moneyAsText = Regex(
            """\b(?:val|var)\s+(?:\w*(?:Total|Price|Cost|Amount|Value|Fee|Margin|Adjustment)|total|price|cost|amount|value|fee|margin|""" +
                """adjustment|labor|direct|external)\s*:\s*String\b""",
        )

        private fun contractsIn(files: List<File>) = files.filter { "-api" in it.invariantSeparatorsPath.substringBefore("/src/") }

        /**
         * Nos contratos (`-api`), decimal viaja tipado: quantidade (minutos inclusive) é `Quantity` e custo unitário é
         * `UnitCost`. `BigDecimal` não aparece em posição nenhuma (campo, parâmetro, retorno, dentro de um genérico como
         * `Map<UUID, BigDecimal>`), e nenhuma quantidade (`quantity`, `physical`, `reserved`, `available`, `consumed`,
         * `remaining`, `required`, `perKit`, `stock`...) é `String`. Dentro do módulo, a conta segue em `BigDecimal`.
         */
        fun decimalsTravelTypedInContracts(files: List<File>): List<String> = cases(contractsIn(files), untypedDecimal)

        private val untypedDecimal = Regex(
            """\bBigDecimal\b|\b(?:\w*(?:Quantity|Physical|Reserved|Available|Consumed|Remaining|Required|PerKit|Stock|Minutes)|""" +
                """quantity|physical|reserved|available|consumed|remaining|required|perKit|stock|initial|completed|lost|""" +
                """minutes)\s*:\s*String\b""",
        )

        private val untypedMoney = Regex(
            """\b(?:\w*(?:Total|Price|Cost|Amount|Rate|Value|Fee|Commission|Tax|Payment|Margin)|total|price|cost|amount|rate|value|""" +
                """fee|commission|tax|payment|fixed|margin)s?\s*:\s*(?:String|BigDecimal|Long|Double)\b""",
        )

        /**
         * Arredondar a centavos (`setScale(2, ...)` ou uma divisão com duas casas) é do kernel: `Money.of`, `Money.per`,
         * `roundedToCents` e `dividedToCents`; a divisão ao inteiro (zero casas, meio para cima), que dá centavos de uma parte
         * em pontos-base, também: `dividedToNearest`. Uma cópia fora dele pode escolher outro modo de arredondar.
         */
        fun moneyIsRoundedInTheKernel(files: List<File>): List<String> =
            cases(files.filter { "platform/kernel/" !in it.invariantSeparatorsPath }, centsRounding)

        private val centsRounding = Regex("""setScale\(\s*2\b|,\s*[02]\s*,\s*(?:RoundingMode\.)?HALF_UP""")

        /** Dinheiro digitado tem duas casas e passa por `isMoneyText`/`moneyText` do kernel; uma cópia do regex diverge no teto. */
        fun moneyTextLivesInTheKernel(files: List<File>): List<String> {
            val copy = Regex("""\\d\{1,2\}\)\?""")
            return files.filter { it.name != "Inputs.kt" }.filter { copy.containsMatchIn(it.readText()) }.map { it.name }
        }

        /**
         * Nenhuma anotação cala o detekt ou o ktlint (o id de uma regra, como `CyclomaticComplexMethod`, `ktlint:` ou o `all`
         * que cala todas num `Suppress`): a regra que atrapalha muda por ADR, e o código que ela reprova muda de forma. O aviso do compilador
         * (`NOTHING_TO_INLINE`) não é regra do harness e pode ser calado.
         */
        fun lintIsNeverSilenced(files: List<File>): List<String> = cases(files, silencedLint)

        private val silencedLint =
            Regex("""@(?:file:)?Suppress(?:Warnings)?\([^)]*["](?:detekt[.:]\w+|ktlint\b[^"]*|[A-Z][a-z]\w*|all|ALL)["]""")

        /**
         * O comentário de documentação descreve a declaração logo abaixo dele. Seguido de linha em branco ou de outro
         * comentário de documentação, ficou órfão: a declaração mudou de lugar ou um teste novo entrou no meio. O comentário
         * comum, de uma estrela só, pode ficar solto (o cabeçalho de um arquivo). O colado na declaração errada também reprova
         * ([StrayDocs]).
         */
        fun docsSitOnTheirDeclaration(files: List<File>): List<String> = files.flatMap { file ->
            val text = file.readText().replace("\r\n", "\n")
            (orphanDoc.findAll(text).map { it.value } + StrayDocs.of(text)).map { "${file.name}: ${firstLine(it)}" }.toList()
        }

        private val orphanDoc = Regex("""/\*\*(?:(?!\*/)[\s\S])*\*/[ \t]*\n[ \t]*(?=\n|/\*\*)""")

        private fun firstLine(doc: String) = doc.lineSequence()
            .map { it.trim().removePrefix("/**").removePrefix("*").removeSuffix("*/").trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

        /** O projeto não usa `!!`: nulo impossível vira `checkNotNull` com mensagem, ou `one(...)` nas consultas JDBC. */
        fun noNotNullAssertion(files: List<File>): List<String> = lines(files, Regex("""[\w)\]]""" + "!".repeat(2)))

        /**
         * Teste sem contexto Spring roda na suíte unitária e entra na mutação; esquecer a tag o esconde de ambas. Casa a
         * anotação inteira: `@TestConfiguration` não é teste (ver `HarnessSelfTest`).
         */
        fun springFreeTestsAreTagged(files: List<File>): List<String> = files.filter { file ->
            val text = file.readText()
            junitTest.containsMatchIn(text) && "@SpringBootTest" !in text && "@Tag(" !in text
        }.map { it.name }

        private val junitTest = Regex("""@Test\b""")

        /** A linha de [files] que casa com [pattern], sem número: o caso continua o mesmo quando o arquivo muda acima dele. */
        private fun cases(files: List<File>, pattern: Regex) = files.flatMap { file ->
            file.readLines().filter { pattern.containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" }
        }

        private fun outsideTheKernel(files: List<File>) = files.filter { RepoFiles.packageOf(it) != "erp.shared.kernel" }

        /**
         * O kernel já tem o atalho: `notFound`, `conflict` e `forbidden` lançam o erro do domínio, e `plain()` escreve o
         * decimal sem zeros à direita. Fora dele, o `throw` ou a conversão escritos à mão são um segundo jeito de fazer o mesmo.
         */
        fun kernelHelpersAreReused(files: List<File>): List<String> = cases(outsideTheKernel(files), rewrittenHelper)

        private val rewrittenHelper =
            Regex("""throw DomainError\.(?:NotFound|Conflict|Forbidden)\b|stripTrailingZeros\(\)\s*\.toPlainString\(\)""")

        /**
         * Lote de ids num `in (...)` usa o `IN_CHUNK` do kernel: um tamanho escrito à mão, ou outra constante, diverge dele. O
         * teto conta valores: com pares ou trios, o lote é a metade ou um terço.
         */
        fun batchesUseInChunk(files: List<File>): List<String> = outsideTheKernel(files).let { sources ->
            cases(sources, Regex("""\.chunked\(\s*\d|const val \w*CHUNK""")) + sources.flatMap { file ->
                tuplesInAFullBatch.findAll(file.readText()).map { "${file.name}: lote de IN_CHUNK com ${it.groupValues[1]}" }
            }
        }

        private val tuplesInAFullBatch = Regex("""\.chunked\(IN_CHUNK\)(?:(?!\.chunked\()[\s\S]){0,600}?"(\(\?(?:,\?)+\))"""")

        /**
         * Leitura dentro de laço é N+1: a consulta roda uma vez por elemento. Reprova, em `application`, a chamada a uma
         * porta (interface de `application` ou da `api` de um contexto) ou a outra classe do Spring (`@Service`, `@Component`)
         * e, nos `adapters`, a leitura do `JdbcTemplate` ou o `one`, dentro de `for`, `forEach` ou `map`, direta ou por outro
         * método da classe ([LoopCalls]). Vale com uma linha só, onde o teto do `noQueryPerRow` não alcança. Gravar e travar em
         * laço não são leituras, o `require` do [AuthorizationService] confere as poucas permissões declaradas na rota, uma por
         * vez, e o laço sobre os lotes de um `chunked` lê um lote inteiro por volta: ficam fora.
         */
        fun noQueryInALoop(classes: JavaClasses): List<String> = classes
            .filter { type -> listOf(useCases, adapters).any { it.matches(type.packageName) } }
            .flatMap { type ->
                LoopCalls.of(type.reflect(), ::isRead).map { call ->
                    "${type.name.substringAfterLast('.')}.${call.method} lê ${call.owner.substringAfterLast('/')}.${call.name} num laço"
                }
            }

        /**
         * A recusa de uma regra de negócio (`ensure`, `ensureNoConflict`, `ensureNotNull`, `conflict`, `throw DomainError`)
         * nasce no domínio: em `application`, o serviço só carrega, chama a regra e grava; o contrato `api` só descreve o
         * que o contexto publica; e o adaptador (`adapters`) só traduz HTTP, SQL ou a resposta do diretório e chama a regra
         * com nome. A forma da entrada JSON (tipo, campos aceitos) mora nos conversores de `platform/web` (`erp.shared.web`),
         * fora destes pacotes. `notFound` e `forbidden` ficam: são o resultado da carga e da autorização, não uma regra.
         */
        fun refusalsAreBornInTheDomain(files: List<File>): List<String> = cases(
            files.filter { RepoFiles.packageOf(it).let { name -> listOf(useCases, contracts, adapters).any { it.matches(name) } } },
            refusal,
        )

        private val contracts = Regex("""erp\.\w+\.api(?:\.\w+)*""")

        private val adapters = Regex("""erp\.\w+\.adapters(?:\.\w+)*""")

        /**
         * A conta de saldo (físico, reservado, recebido, perdido, encomendado...) é regra de negócio: em `application`, o
         * serviço não subtrai saldos, chama a regra com nome do domínio ou do tipo da `api` (`MaterialLedger.available`,
         * `KitBalance.unreserved`, `ReceiptPolicy.balance`, `ProductionOrder.receivable`). Vale também o nome com prefixo ou
         * sufixo (`totalReceived`, `reservedKits`), o `minus` escrito por extenso e a soma (`sumOf { }`) seguida de subtração.
         * O hífen de um texto não é conta; a conta dentro de `${…}` é.
         */
        fun balancesAreCountedInTheDomain(files: List<File>): List<String> =
            files.filter { useCases.matches(RepoFiles.packageOf(it)) }.flatMap { file ->
                file.readLines().filter { balanceArithmetic.containsMatchIn(KotlinText.withoutText(it)) }
                    .map { "${file.name}: ${it.trim()}" }
            }

        private val balanceArithmetic = Regex(
            """(?:physical|reserved|available|received|quantity|delivered|lost|sold|produced|consumed|held|opening|returned|""" +
                """ordered|remaining|shipped|pending)\w*\)?\s*(?:-\s*[\w(]|\.minus\()|\bsumOf\s*\{[^{}]*}\s*-\s*[\w(]""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * ADR 0041: a OS com o andamento (`OrderInWork`) tem um leitor só, o `OrderProgress`, que lê as quatro partes dela.
         * Devolve os arquivos que a constroem: ele e o do próprio tipo, que devolve a OS alterada (`with`, `receiving`).
         */
        fun buildersOfTheOrderInWork(files: List<File>): List<String> =
            files.filter { orderInWorkBuilt.containsMatchIn(KotlinText.code(it.readText())) }.map { it.name }.sorted()

        private val orderInWorkBuilt = Regex("""\bOrderInWork\s*\(|::OrderInWork\b""")

        /**
         * ADR 0041: a `ProductionOrder` só tem o que a linha dela guarda, e quem lê a linha preenche cada campo com o que veio dela. O
         * que o `RowMapper` deixa de fora, ou preenche com outra coisa, depende de quem carrega a OS, e a conta que o lê sai errada
         * quando ninguém o preenche: o lugar dele é o `OrderInWork`. A `var` no corpo da classe também não sai da linha.
         */
        fun theOrderHasOnlyWhatItsRowKeeps(files: List<File>): List<String> {
            val code = files.map { KotlinText.code(it.readText()) }
            val (constructor, body) = code.firstNotNullOf { text ->
                orderFields.find(text)?.let { found ->
                    KotlinText.enclosed(text, found.range.last).let { it to text.substring(found.range.last + it.length) }
                }
            }
            val fields = Regex("""\bva[lr] (\w+)""").findAll(constructor).map { it.groupValues[1] }.toList()
            val changed = Regex("""(?m)^ {4}(?:\w+ )*var (\w+)""").findAll(body).map { it.groupValues[1] }
            val (text, reader) = code.firstNotNullOf { text -> orderReader.find(text)?.let { text to it } }
            val (row, before) = reader.destructured
            val read = Regex("""\bval (\w+) = [^\n]*\b$row\b""").findAll(before).map { it.groupValues[1] } + row
            val fromTheRow = Regex("""\b(?:${read.joinToString("|")})\b""")
            val filled = KotlinText.arguments(KotlinText.enclosed(text, reader.range.last)).mapIndexed { index, argument ->
                val named = Regex("""(\w+) = ([\s\S]*)""").matchEntire(argument)?.destructured
                (named?.component1() ?: fields[index]) to (named?.component2() ?: argument)
            }.filter { (_, value) -> fromTheRow.containsMatchIn(value) }.map { it.first }
            return (fields - filled.toSet() + changed).map { "$it não sai da linha da OS" }
        }

        private val orderFields = Regex("""\bclass ProductionOrder\(""")
        private val orderReader = Regex("""\bRowMapper \{ (\w+), _ ->((?:(?!\bRowMapper\b)[\s\S])*?)\bProductionOrder\(""")

        /**
         * O contrato só oferece o que outro contexto chama (ADR 0047): o método de uma interface de `api` que só o próprio contexto
         * chama mora no módulo dono. A chamada de dentro da `api` conta (o método pronto que chama outro), e a interface que outro
         * contexto implementa fica de fora: quem a chama é o dono.
         */
        fun contractMethodsServeOtherContexts(classes: JavaClasses): List<String> {
            val calls = classes.flatMap<JavaClass, JavaAccess<*>> { it.methodCallsFromSelf + it.methodReferencesFromSelf }
                .groupBy { baseName(it.target.name) }
            return classes.filter { it.isInterface && !it.isAnnotation && it.layer() == "api" && it.context() != null }
                .filter { contract -> classes.none { it.isAssignableTo(contract.name) && it.servesAnother(contract) } }
                .flatMap { contract ->
                    contract.methods.map { it.name }.filterNot { '$' in it }.distinct().filter { method ->
                        calls[method].orEmpty().none { call ->
                            val caller = call.originOwner
                            val own = caller.context() == contract.context() && caller.layer() == "api"
                            call.targetOwner.belongsTo(contract) &&
                                (caller.servesAnother(contract) || own && baseName(call.origin.name) != method)
                        }
                    }.map { "${contract.simpleName}.${it.substringBefore('-')} só serve ao próprio contexto" }
                }
        }

        private fun JavaClass.servesAnother(contract: JavaClass) = context().let { it != null && it != contract.context() }

        /** O Kotlin guarda o corpo pronto de um método de interface também em `DefaultImpls`. */
        private fun JavaClass.belongsTo(contract: JavaClass) = isAssignableTo(contract.name) || name == "${contract.name}\$DefaultImpls"

        /** O nome de um método chamado com os valores padrão, sem o sufixo que o Kotlin lhe dá. */
        private fun baseName(method: String) = method.removeSuffix("\$default")

        private val refusal = Regex("""\bensure(NoConflict|NotNull)?\s*\(|throw DomainError\.(Invalid|Conflict)\b|\bconflict\(""")

        /**
         * Número dentro do SQL é número mágico que o detekt não vê: um tamanho, um teto ou uma janela de tempo vai como
         * parâmetro (`?`) ou como constante com nome interpolada. Ficam de fora os de um dígito (`limit 1`, `select 1`,
         * `utc_timestamp(6)`), menos o de um `interval`.
         */
        fun sqlNumbersHaveNames(files: List<File>): List<String> =
            files.filter { ".adapters.persistence" in RepoFiles.packageOf(it) }.flatMap { file ->
                KotlinText.codeLiterals(file.readText()).filter { sqlCommand.containsMatchIn(it) }.flatMap { sql ->
                    looseNumber.findAll(sql.replace(interpolation, "")).map { "${file.name}: ${it.value}" }
                }
            }

        private val sqlCommand = Regex("""\b(?:select|insert|update|delete)\b""", RegexOption.IGNORE_CASE)
        private val interpolation = Regex("""\$\{[^}]*}|\$\w+""")
        private val looseNumber = Regex("""(?<![\w$.])\d{2,}(?!\w)|\binterval\s+\d+""", RegexOption.IGNORE_CASE)

        /**
         * O repositório só lê colunas: o corpo de um `RowMapper` (a lambda cujo parâmetro chama um `get…` do `ResultSet`)
         * ou de uma função que recebe `ResultSet` não decide com `when`, `if` ou `takeIf`, a não ser para tratar coluna
         * nula. A decisão (status, tipo) mora no domínio, que recebe as colunas.
         */
        fun mappersOnlyReadColumns(files: List<File>): List<String> = files.filter { ".adapters.persistence" in RepoFiles.packageOf(it) }
            .flatMap { file ->
                mappers(KotlinText.code(file.readText())).flatMap(KotlinText::decisions).distinct().map { "${file.name}: $it" }
            }

        private val lambdaHead = Regex("""\{\s*(\w+)\s*(?:,\s*\w+\s*)?->""")
        private val resultSetFunction = Regex("""fun\s+(?:ResultSet\.\w+|\w+\s*\([^)]*\bResultSet\b)""")

        private fun mappers(code: String): List<String> {
            val lambdas = lambdaHead.findAll(code).mapNotNull { head ->
                KotlinText.enclosed(code, head.range.first).takeIf { Regex("""\b${head.groupValues[1]}\.get[A-Z]\w*\(""") in it }
            }
            val functions = resultSetFunction.findAll(code).map { KotlinText.declaration(code, it.range.first) }
            return (lambdas + functions).toList()
        }

        /**
         * O controller só converte e repassa: em `adapters/web`, nenhum `if` além da conversão de nulo, nenhum `when`,
         * nenhuma comparação (`<`, `<=`, `in setOf`, faixa `a..b`) e nenhuma conta (`*`, `/`, `%`, `+`/`-` com número).
         * O que decide ou calcula (um limite, minutos em segundos) mora no domínio.
         */
        fun controllersOnlyConvert(files: List<File>): List<String> = files.filter { ".adapters.web" in RepoFiles.packageOf(it) }
            .flatMap { file ->
                val code = KotlinText.code(file.readText())
                val reckoning = reckonings.findAll(code).map { KotlinText.lineAt(code, it.range.first) }
                (KotlinText.decisions(code) + reckoning).distinct().map { "${file.name}: $it" }
            }

        private val reckonings = Regex(
            """\s(?:<|<=|>|>=)\s|!?\bin\s+(?:setOf|listOf|arrayOf)\b|!?\bin\s+[\w.()]+\s*\.\.|\s[*/%]\s|\s[+-]\s*\d|\d\s*[+-]\s""",
        )

        /**
         * ADR 0010: saldo baixa com teto. Todo `update ... set x = x - ?` tem `x >= ?` no mesmo comando, com ou sem apelido da
         * tabela e também quando o que sai é outra coluna (`x = x - y` pede `x >= y`), e a chamada que o executa confere a
         * contagem (`db.update(...) == 1`): sem a conferência, a baixa recusada pelo teto passaria calada.
         * Nem baixa disfarçada de soma: a função do adaptador não recebe delta com sinal (`delta`, `…Change`), que somado
         * (`x = x + ?`) tiraria saldo sem teto; quem tira chama a baixa.
         */
        fun debitsHaveACeiling(files: List<File>): List<String> = files.filter { ".adapters.persistence" in RepoFiles.packageOf(it) }
            .flatMap { file ->
                val text = file.readText().replace("\r\n", "\n")
                KotlinText.literals(text).filter { "update" in it.value.lowercase() }.flatMap { sql ->
                    debit.findAll(sql.value).filter { match ->
                        val (column, taken) = match.destructured
                        val ceiling = Regex("""\b$column\s*>=\s*(?:\w+\.)?${Regex.escape(taken)}(?!\w)""")
                        !ceiling.containsMatchIn(sql.value) || !counted(text, sql.range.first)
                    }.map { "${file.name}: ${sql.value.lines().first().trim()}" }
                }.distinct() + signedDelta.findAll(text).map { "${file.name}: ${it.groupValues[1]} recebe delta com sinal" }
            }

        /**
         * ADR 0046: o físico da conta de material (`stock_account.physical`) só muda pelo gatilho do lançamento, que soma toda linha
         * do razão, venha de onde vier. Um comando do código que o gravasse contaria duas vezes, ou sem lançamento.
         */
        fun onlyTheLedgerMovesTheBalance(files: List<File>): List<String> = files.flatMap { file ->
            KotlinText.codeLiterals(file.readText()).filter(balanceWritten::containsMatchIn)
                .map { "${file.name}: ${it.lines().first().trim()}" }
        }

        /** A conta pode vir em qualquer posição do `update`, inclusive numa junção. */
        private val balanceWritten = Regex(
            """\b(?:insert\s+(?:ignore\s+)?into|replace\s+into)\s+stock_account\b[^;]*\bphysical\b""" +
                """|\bupdate\b[^;]*\bstock_account\b[^;]*\bset\b[^;]*\bphysical\s*=""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * ADR 0045: o total dos movimentos de peças (`piece_movement_total`) só muda pelo gatilho do movimento, e nenhum comando do
         * código o grava; o das OS encerradas (`production_settled_part` e a marca `parts_settled_at`), só no `JdbcSettledParts`,
         * atrás do `SettledParts`, que soma e tira a mesma conta; e a marca das separações que ele já inclui
         * (`assembly_separation.settled`), só no `JdbcSeparations`. O que as baixas usaram de cada entrada do intermediário
         * (`internal_receipt.consumed`, ADR 0052) também é só dos gatilhos. Um segundo escritor deixaria o saldo diferente da
         * história.
         */
        fun partTotalsHaveOneWriter(files: List<File>): List<String> = files.flatMap { file ->
            val foreign = storedPartTotals.filterValues { it != file.name }.keys
            KotlinText.codeLiterals(file.readText()).filter { sql -> foreign.any { it.containsMatchIn(sql) } }
                .map { "${file.name}: ${it.lines().first().trim()}" }
        }

        private const val WRITE = """\b(?:insert\s+(?:ignore\s+)?into|replace\s+into|update|delete\s+from)\s+"""

        /** O que cada comando grava e o único arquivo que pode; nulo, nenhum. */
        private val storedPartTotals = mapOf(
            "piece_movement_total\\b" to null,
            "production_settled_part\\b" to "JdbcSettledParts.kt",
            "production_order\\b[^;]*\\bparts_settled_at\\b" to "JdbcSettledParts.kt",
            "assembly_separation\\b[^;]*\\bsettled\\b" to "JdbcSeparations.kt",
            "internal_receipt\\b[^;]*\\bconsumed\\b" to null,
        ).mapKeys { (table, _) -> Regex(WRITE + table, RegexOption.IGNORE_CASE) }

        /** A coluna, com ou sem o apelido da tabela e o piso do `greatest`, e o que sai dela: o parâmetro, outra coluna ou uma conta. */
        private val debit = Regex("""\b(\w+)\s*=\s*(?:greatest\(\s*)?(?:\w+\.)?\1\s*-\s*(?:\w+\.)?([\w?(]+)""")
        private val signedDelta = Regex("""fun (\w+)\([^)]*\b(?:delta|\w+Change)\s*:\s*(?:Int|Long|BigDecimal)\b""")

        /** A chamada `.update(` que contém a posição [at] é comparada com 1 logo depois de fechar. */
        private fun counted(text: String, at: Int): Boolean {
            val call = text.lastIndexOf(".update(", at)
            if (call < 0) return false
            val open = call + ".update".length
            val end = open + KotlinText.enclosed(text, open).length + 1
            return Regex("""^\s*==\s*1\b""").containsMatchIn(text.substring(end + 1))
        }

        private val useCases = Regex("""erp\.\w+\.application""")
        private val port = Regex("""erp/\w+/(application|api(?:/\w+)?)/\w+""")

        /**
         * O verbo de gravação inteiro, no começo do nome: `reserve` e `reserveAll` gravam; `reserved`, `released`, `stored` e
         * `opened` são leituras e entram na regra.
         */
        private val writes = Regex(
            """^(insert|save|record|store|update|delete|remove|add|append|write|lock|open|publish|create|mark|replace|reserve|""" +
                """release|relinquish|consume|register|close|cancel|link|assign|advance|changed|notify)(?![a-z])""",
        )

        /** Leitura é a chamada a uma porta ou a outra classe do Spring que devolve algo e cujo nome não é de gravação nem de trava. */
        private fun isRead(owner: String, name: String, descriptor: String) = isReadPort(owner, name, descriptor) ||
            owner.startsWith("org/springframework/jdbc/core/") && name.startsWith("query") ||
            owner == "erp/shared/adapters/persistence/JdbcKt" && name == "one"

        /** A conferência (`require…`) lê para recusar, mesmo sem devolver nada; só a do [AuthorizationService] fica de fora. */
        private fun isReadPort(owner: String, name: String, descriptor: String): Boolean {
            val checks = name.startsWith("require")
            if (!port.matches(owner) || writes.containsMatchIn(name) || descriptor.endsWith(")V") && !checks) return false
            val type = runCatching { Class.forName(owner.replace('/', '.')) }.getOrNull() ?: return false
            return type.isInterface ||
                AnnotatedElementUtils.hasAnnotation(type, Component::class.java) && !(checks && type == AuthorizationService::class.java)
        }
    }
}
