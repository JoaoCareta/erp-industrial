package erp.portrait

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import erp.access.api.Permission
import erp.access.api.RequiresAction
import erp.access.api.UnitRoutes
import erp.harness.RepoFiles
import erp.shared.adapters.persistence.Migrations
import erp.shared.adapters.persistence.SchemaModule
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantEvent
import erp.shared.web.ErrorHandler
import erp.shared.web.PublicRoute
import erp.shared.web.SignedInRoute
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.context.event.EventListener
import org.springframework.security.web.SecurityFilterChain
import org.springframework.util.ClassUtils
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.util.Properties
import javax.sql.DataSource
import kotlin.reflect.full.primaryConstructor

/** Uma operação HTTP mapeada: o método (`*` quando o mapeamento aceita todos), o caminho e o handler. */
data class Route(val method: String, val path: String, val handler: HandlerMethod) {
    val key get() = "$method $path"
}

/** Todas as operações do `RequestMappingHandlerMapping`, ordenadas por caminho e método. */
fun RequestMappingHandlerMapping.routes(): List<Route> = handlerMethods.flatMap { (info, handler) ->
    val methods = info.methodsCondition.methods.map { it.name }.ifEmpty { listOf("*") }
    info.patternValues.flatMap { path -> methods.map { Route(it, path, handler) } }
}.sortedWith(compareBy({ it.path }, { it.method }))

/**
 * Retrato estático do sistema montado: rotas, beans, permissões, fatos e ouvintes, erros, módulos do Flyway, propriedades,
 * classes e recursos. Um bean, rota ou recurso que some (um módulo fora do classpath da aplicação) muda o retrato.
 */
@SpringBootTest
@Import(PortraitClock::class)
@Tag("portrait")
class SystemPortraitTest @Autowired constructor(
    @param:Qualifier("requestMappingHandlerMapping") val mapping: RequestMappingHandlerMapping,
    val context: ConfigurableApplicationContext,
    val migrations: Migrations,
) {
    private val production = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("erp")
    private val families = listOf(SecurityFilterChain::class.java, Flyway::class.java, DataSource::class.java)

    @Test fun systemMatchesTheRecordedPortrait() {
        val lines = routes() + beans() + permissions() + events() + listeners() + errors() + flyway() + properties() + classes() +
            resources()
        assertMatchesContract("system-portrait.txt", lines.joinToString("\n"))
    }

    private fun routes() = mapping.routes().map { route ->
        val handler = route.handler
        val unit = handler.beanType.getAnnotation(UnitRoutes::class.java)?.module?.key ?: "-"
        "route|${route.key}|${handler.beanType.name}#${handler.method.name}|auth=${auth(handler)}|unit=$unit"
    }.sorted()

    private fun auth(handler: HandlerMethod): String {
        val required = handler.getMethodAnnotation(RequiresAction::class.java)
        return when {
            required != null -> "RequiresAction:" + required.actions.joinToString("+") { it.key } +
                (if (required.sector) "/sector" else "") + (if (required.group) "/group" else "")
            handler.hasMethodAnnotation(SignedInRoute::class.java) -> "SignedInRoute"
            handler.hasMethodAnnotation(PublicRoute::class.java) -> "PublicRoute"
            // BoundariesTest.everyRouteDeclaresItsAuthorization: rota do ERP sem marca chama o Authorizer.
            handler.beanType.name.startsWith("erp.") -> "Authorizer"
            else -> "-"
        }
    }

    /**
     * Beans de classes de produção do ERP e, pelo tipo da família, a cadeia de segurança, o Flyway e o `DataSource`. A
     * implementação da família não entra: nos testes, o `DataSource` é o `WriteCounter`, e os componentes de teste
     * (`FactDiscipline`, `WriteCounter`) ficam de fora por não serem de produção.
     */
    private fun beans() = context.beanDefinitionNames.mapNotNull { name ->
        val type = beanType(name) ?: return@mapNotNull null
        val family = families.firstOrNull { it.isAssignableFrom(type) }
        when {
            family != null -> "bean|$name|${family.name}"
            production.contain(type.name) -> "bean|$name|${type.name}"
            else -> null
        }
    }.sorted()

    /** O tipo declarado quando o objeto é um lambda (nome oculto, muda a cada execução); sem o proxy do Spring nos demais. */
    private fun beanType(name: String): Class<*>? {
        val type = context.getType(name) ?: return null
        if (!type.isHidden) return ClassUtils.getUserClass(type)
        return context.beanFactory.getMergedBeanDefinition(name).resolvableType.resolve()
    }

    private fun permissions() = Permission.entries.map { "permission|${it.key}" }.sorted()

    private fun events() = production.filter { it.isAssignableTo(PlantEvent::class.java) && it.name != PlantEvent::class.java.name }
        .map { "event|${it.name}" }.sorted()

    private fun listeners() = production.flatMap { it.methods }
        .filter { it.isAnnotatedWith(EventListener::class.java) || it.isMetaAnnotatedWith(EventListener::class.java) }
        .map { "listener|${it.rawParameterTypes.first().name}|${it.owner.name}#${it.name}" }.sorted()

    /** O status vem do próprio `ErrorHandler`, com uma instância de cada tipo. */
    private fun errors() = DomainError::class.sealedSubclasses.map { type ->
        val constructor = checkNotNull(type.primaryConstructor) { "sem construtor primário em ${type.simpleName}" }
        val error = constructor.callBy(mapOf(constructor.parameters.first() to "retrato"))
        "error|${type.qualifiedName}|${ErrorHandler().domain(error).statusCode.value()}"
    }.sorted()

    /** Uma linha por migração de cada módulo, na ordem em que sobem; o checksum do Flyway ignora o fim de linha. */
    private fun flyway() = migrations.modules.flatMapIndexed { order, module ->
        val table = module.configuration.table
        val key = SchemaModule.entries.single { it.history == table }.key
        val locations = module.configuration.locations.joinToString(",") { it.descriptor }
        module.info().all().map { "flyway|${order + 1}|$key|$locations|$table|${it.version}|${it.script}|${it.checksum}" }
    }

    private fun properties(): List<String> {
        val properties = Properties()
        javaClass.getResourceAsStream("/application.properties").use { stream ->
            properties.load(checkNotNull(stream) { "application.properties fora do classpath" }.reader(Charsets.UTF_8))
        }
        return properties.stringPropertyNames().map { key ->
            val secret = listOf("password", "secret").any { it in key.lowercase() }
            "property|$key=${if (secret) "***" else properties.getProperty(key)}"
        }.sorted()
    }

    private fun classes() = production.map { "class|${it.name}" }.sorted()

    /**
     * Cada arquivo de `src/main/resources`, lido do classpath: um recurso que o build deixou de empacotar reprova aqui.
     * O hash é do texto com fim de linha `\n`, igual no Windows (checkout com CRLF) e no CI. `tools/` não entra no produto.
     */
    private fun resources(): List<String> {
        val roots = RepoFiles.modules().filterNot { it.relativeTo(RepoFiles.root).invariantSeparatorsPath.startsWith("tools/") }
            .map { it.resolve("src/main/resources") }.filter { it.isDirectory }
        return roots.flatMap { root -> root.walk().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath } }
            .map { path ->
                val bytes = checkNotNull(javaClass.getResourceAsStream("/$path")) { "$path fora do classpath" }.use { it.readBytes() }
                "resource|$path|${sha256(String(bytes, Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8))}"
            }.sorted()
    }
}
