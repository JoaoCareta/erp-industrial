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
import erp.access.application.AdministrationGate
import erp.shared.kernel.Keyed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional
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

    /** A fábrica trafega como `PlantId`. O texto só existe no `@PathVariable` do adaptador web e no parâmetro do SQL. */
    @Test fun plantTravelsAsPlantId() {
        val loose = Regex("""(?<!@PathVariable )\bplant: String\b""")
        val violations = File("src/main/kotlin/erp").walk().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
            file.readLines().withIndex().filter { loose.containsMatchIn(it.value) }.map { "${file.name}:${it.index + 1}" }
        }.toList()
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
