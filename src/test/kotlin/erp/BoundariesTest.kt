package erp

import com.tngtech.archunit.core.domain.Dependency
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ConditionEvents
import com.tngtech.archunit.lang.SimpleConditionEvent
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import erp.access.api.Authorizer
import erp.access.api.PersonScopes
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.access.application.AdministrationGate
import erp.access.application.AuthorizationService
import erp.access.domain.PermissionCatalog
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
 */
@Tag("architecture")
class BoundariesTest {
    private val classes = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("erp")

    private val contexts =
        setOf("access", "costs", "dashboard", "engineering", "outsourcing", "planning", "production", "purchasing", "sales", "stock")

    private fun JavaClass.context() = packageName.split('.').getOrNull(1)?.takeIf { it in contexts }

    private fun JavaClass.layer() = packageName.split('.').getOrNull(2)

    @Test fun contextsSeeEachOtherOnlyThroughTheirApi() {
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
        }).check(classes)
    }

    @Test fun contextsHaveNoCycles() {
        slices().matching("erp.(*)..").should().beFreeOfCycles().check(classes)
    }

    @Test fun layersPointInward() {
        noClasses().that().resideInAPackage("erp.*.domain..").should().dependOnClassesThat()
            .resideInAnyPackage(
                "org.springframework..",
                "java.sql..",
                "erp.*.application..",
                "erp.*.adapters..",
                "tools.jackson..",
                "jakarta..",
            )
            .check(classes)
        noClasses().that().resideInAPackage("erp.*.application..").should().dependOnClassesThat()
            .resideInAnyPackage("erp.*.adapters..", "org.springframework.jdbc..", "org.springframework.web..", "jakarta.servlet..")
            .check(classes)
        noClasses().that().resideInAPackage("erp.*.api..").should().dependOnClassesThat()
            .resideInAnyPackage("erp.*.application..", "erp.*.adapters..", "org.springframework..")
            .check(classes)
    }

    @Test fun transactionsBelongToUseCases() {
        noClasses().that().resideOutsideOfPackage("erp.*.application..").should().beAnnotatedWith(Transactional::class.java).check(classes)
        methods().that().areAnnotatedWith(Transactional::class.java).should().beDeclaredInClassesThat()
            .resideInAPackage("erp.*.application..").check(classes)
    }

    @Test fun sqlStaysInPersistenceAdapters() {
        noClasses().that().resideOutsideOfPackage("erp.*.adapters.persistence..").should().dependOnClassesThat()
            .resideInAPackage("org.springframework.jdbc..").check(classes)
    }

    @Test fun httpStaysInWebAdapters() {
        classes().that().areAnnotatedWith(RestController::class.java).should()
            .resideInAnyPackage("erp.*.adapters.web..", "erp.shared.web..").check(classes)
        noClasses().should().dependOnClassesThat().haveFullyQualifiedName(
            "org.springframework.web.server.ResponseStatusException",
        ).check(classes)
        noClasses().that().resideOutsideOfPackages("erp.*.adapters.web..", "erp.shared.web..", "erp.access.adapters..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework.security..").check(classes)
    }

    /** Enums trafegam pela chave: o nome Kotlin em maiúsculas nunca chega ao JSON, às rotas ou ao banco (glossário). */
    @Test fun enumsCarryAStableKey() {
        classes().that().areEnums().should().implement(Keyed::class.java).check(classes)
    }

    /** A conversão do Spring aceita também o nome da constante (`PART`): a rota recebe o texto e chama o `parse` do enum. */
    @Test fun routesReceiveEnumKeysAsText() {
        val typed = classes.filter { it.isAnnotatedWith(RestController::class.java) }.flatMap { it.methods }
            .filter { method -> method.rawParameterTypes.any { it.isEnum } }.map { it.fullName }
        assertEquals(emptyList<String>(), typed)
    }

    /**
     * Todo comando da administração termina em `AdministrationGate.done`, que audita a ação e publica o fato juntos:
     * esquecer o fato num comando novo exigiria esquecer também a auditoria, e este teste falha antes.
     */
    @Test fun administrationCommandsCloseThroughTheGate() {
        val services = classes.filter { it.packageName == "erp.access.application" && it.simpleName.endsWith("AdministrationService") }
        val commands = services.flatMap { service ->
            service.methods.filter { method ->
                method.isAnnotatedWith(Transactional::class.java) && !method.getAnnotationOfType(Transactional::class.java).readOnly
            }
        }
        assertTrue(commands.size >= services.size)
        assertEquals(emptyList<String>(), commands.filterNot { reachesDone(it) }.map { it.fullName })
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
    @Test fun onlyTheGatePublishesAccessFacts() {
        val publishers = classes.filter { it.packageName.startsWith("erp.access") && !it.isEquivalentTo(AdministrationGate::class.java) }
            .flatMap { it.methodCallsFromSelf }
            .filter { it.targetOwner.isAssignableTo(ApplicationEventPublisher::class.java) }
            .map { it.originOwner.simpleName }.distinct()
        assertEquals(emptyList<String>(), publishers)
    }

    /**
     * Toda rota declara a autorização: `@RequiresAction`, uma chamada ao `Authorizer` alcançável a partir do handler
     * (no controller ou no serviço), `@SignedInRoute` (só a própria conta) ou `@PublicRoute`. Sem nada disso, o
     * interceptador deixa passar qualquer token válido. As rotas públicas são exatamente as do `permitAll`.
     */
    @Test fun everyRouteDeclaresItsAuthorization() {
        val handlers = classes.filter { it.isAnnotatedWith(RestController::class.java) }.flatMap { it.methods }
            .filter { method -> routeAnnotations.any { method.isAnnotatedWith(it) } }
        assertTrue(handlers.size > 50)
        val open = handlers.filterNot { method ->
            method.isAnnotatedWith(RequiresAction::class.java) || method.isAnnotatedWith(PublicRoute::class.java) ||
                method.isAnnotatedWith(SignedInRoute::class.java) || authorizes(method)
        }
        assertEquals(emptyList<String>(), open.map { it.fullName })
        val public = handlers.filter { it.isAnnotatedWith(PublicRoute::class.java) }.map { method ->
            method.getAnnotationOfType(GetMapping::class.java).value.single()
        }
        assertEquals(PUBLIC_ROUTES.sorted(), public.sorted())
    }

    /**
     * Rota de unidade sem `@ScopedProjection` fica num controller que declara o módulo com `@UnitRoutes`: é por ele que o
     * `UnitProjectionGuard` exige o módulo inteiro da conta gerenciada. O módulo existe no catálogo de permissões.
     */
    @Test fun unitRoutesDeclareTheirModule() {
        val unmarked = classes.filter { it.isAnnotatedWith(RestController::class.java) && !it.isAnnotatedWith(UnitRoutes::class.java) }
            .flatMap { it.methods }
            .filter { method -> !method.isAnnotatedWith(ScopedProjection::class.java) && path(method).startsWith("/api/units/") }
            .map { it.fullName }
        assertEquals(emptyList<String>(), unmarked)
        val modules = PermissionCatalog.modules.map { it.id }.toSet()
        assertEquals(emptyList<UnitModule>(), UnitModule.entries.filter { it != UnitModule.ADMINISTRATION && it.key !in modules })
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

    private fun authorizes(method: JavaMethod, seen: MutableSet<JavaMethod> = mutableSetOf()): Boolean = seen.add(method) &&
        method.methodCallsFromSelf.any { call ->
            val owner = call.targetOwner
            authorizers.any { owner.isAssignableTo(it) } ||
                owner.packageName.startsWith("erp.") && call.target.resolveMember().map { authorizes(it, seen) }.orElse(false)
        }

    /** A fábrica trafega como `PlantId`. O texto só existe no `@PathVariable` do adaptador web e no parâmetro do SQL. */
    @Test fun plantTravelsAsPlantId() {
        val loose = Regex("""(?<!@PathVariable )\bplant: String\b""")
        val violations = File("src/main/kotlin/erp").walk().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
            file.readLines().withIndex().filter { loose.containsMatchIn(it.value) }.map { "${file.name}:${it.index + 1}" }
        }.toList()
        assertEquals(emptyList<String>(), violations)
    }

    /** Dinheiro digitado tem duas casas e passa por `isMoneyText`/`moneyText` do kernel; uma cópia do regex diverge no teto. */
    @Test fun moneyTextLivesInTheKernel() {
        val copy = Regex("""\\d\{1,2\}\)\?""")
        val violations = File("src/main/kotlin/erp").walk().filter { it.isFile && it.extension == "kt" && it.name != "Inputs.kt" }
            .filter { copy.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), violations)
    }

    /** O projeto não usa `!!`: nulo impossível vira `checkNotNull` com mensagem, ou `one(...)` nas consultas JDBC. */
    @Test fun noNotNullAssertion() {
        val bang = Regex("""[\w)\]]""" + "!".repeat(2))
        val violations = listOf("src/main/kotlin", "src/test/kotlin").flatMap { root ->
            File(root).walk().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
                file.readLines().withIndex().filter { bang.containsMatchIn(it.value) }.map { "${file.name}:${it.index + 1}" }
            }.toList()
        }
        assertEquals(emptyList<String>(), violations)
    }

    /** Teste sem contexto Spring roda na suíte unitária e entra na mutação; esquecer a tag o esconde de ambas. */
    @Test fun springFreeTestsAreTagged() {
        val untagged = File("src/test/kotlin/erp").walk().filter { it.isFile && it.extension == "kt" }.filter { file ->
            val text = file.readText()
            "@Test" in text && "@SpringBootTest" !in text && "@Tag(" !in text
        }.map { it.name }.toList()
        assertEquals(emptyList<String>(), untagged)
    }
}
