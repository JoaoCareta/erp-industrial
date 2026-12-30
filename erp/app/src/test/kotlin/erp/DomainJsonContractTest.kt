package erp

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import erp.harness.RepoFiles
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.domain.MovementKind
import erp.stock.domain.Posting
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.lang.reflect.InvocationTargetException
import java.math.BigDecimal
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KClassifier
import kotlin.reflect.KType
import kotlin.reflect.KVisibility
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/**
 * Retrato do JSON de cada classe de dados do domínio, do núcleo e do contrato da Fábrica (a tela de Permissões envia e recebe
 * essas), montada duas vezes com valores de exemplo (booleanos verdadeiros e depois falsos). Uma propriedade renomeada, removida
 * ou calculada de outro jeito muda o retrato: a mudança de contrato tem de ser intencional. Para aceitar a nova forma, apague
 * `contract/domain-json.txt` e rode o teste de novo.
 */
@Tag("unit")
class DomainJsonContractTest {
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    private val classes = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("erp")
        .filter { it.packageName.endsWith(".domain") || it.packageName in setOf("erp.shared.kernel", "erp.plant.api") }
        .map { it.reflect().kotlin }
        .filter { it.isData && it.visibility == KVisibility.PUBLIC }
        .sortedBy { it.qualifiedName }

    @Test fun domainJsonMatchesTheRecordedContract() {
        val current = classes.joinToString("\n") { type ->
            "${type.qualifiedName}\n  ${render(type, true)}\n  ${render(type, false)}"
        }
        val recorded = javaClass.getResource("/contract/domain-json.txt")?.readText()
        if (recorded == null) {
            val file = RepoFiles.root.resolve("erp/app/src/test/resources/contract/domain-json.txt").toPath()
            Files.createDirectories(file.parent)
            Files.writeString(file, current + "\n")
            fail<Nothing>("Retrato criado em $file; revise e rode de novo")
        }
        assertEquals(recorded.replace("\r\n", "\n").trim(), current)
    }

    /** Um exemplo que não monta é falha do teste, nunca uma linha do retrato: a classe ficaria sem contrato conferido. */
    private fun render(type: KClass<*>, flag: Boolean): String = try {
        json.writeValueAsString(Sample(flag).build(type, 0))
    } catch (e: Exception) {
        val cause = generateSequence<Throwable>(e) { it.cause }.firstOrNull { it !is InvocationTargetException } ?: e
        fail("Sem exemplo para ${type.qualifiedName}: ensine o tipo a Sample", cause)
    }

    /** Valores determinísticos: [flag] alterna booleanos, números, datas e constantes de enum entre as duas montagens. */
    private class Sample(private val flag: Boolean) {
        /** Parâmetros cujo construtor recusa a última constante do enum. */
        private val pinned = mapOf<Pair<KClass<*>, String>, Any>((Posting.Incoming::class to "kind") to MovementKind.RECEIPT)

        /** [bound] liga os parâmetros de tipo da classe aos argumentos de quem a usa (`Replacement<Long?>`). */
        fun build(type: KClass<*>, depth: Int, bound: Map<KClassifier, KType> = emptyMap()): Any {
            // A versão do produto congela a ficha da peça: PublicationSnapshot › PartVersion › PartSnapshot ›
            // MaterialNames › Item › ItemInput.
            check(depth < 6) { "aninhamento profundo demais em ${type.simpleName}" }
            type.objectInstance?.let { return it }
            if (type.isSealed) return build(type.sealedSubclasses.first(), depth + 1)
            val constructor = type.primaryConstructor ?: error("sem construtor primário em ${type.simpleName}")
            constructor.isAccessible = true
            return constructor.callBy(
                constructor.parameters.associateWith {
                    val name = it.name.orEmpty()
                    pinned[type to name]?.takeUnless { flag } ?: of(it.type, name, depth, bound)
                },
            )
        }

        private fun argument(type: KType, index: Int, name: String, depth: Int, bound: Map<KClassifier, KType>) =
            of(type.arguments[index].type ?: error("projeção estrela em $name"), name, depth, bound)

        /** Os dois exemplos de cada tipo simples, pelo nome do parâmetro: o primeiro na montagem verdadeira. */
        private val scalars: Map<KClass<*>, (String) -> Pair<Any, Any>> = mapOf(
            String::class to { name -> "$name-a" to "$name-b" },
            Int::class to { _ -> 7 to 3 },
            // O atual de um ajuste nunca é igual ao valor para onde ele vai.
            Long::class to { name -> if (name == "current") 40L to 12L else 7L to 3L },
            Double::class to { _ -> 7.5 to 3.5 },
            Boolean::class to { _ -> true to false },
            BigDecimal::class to { _ -> BigDecimal("7.25") to BigDecimal("3.50") },
            Money::class to { _ -> Money.of(BigDecimal("7.25")) to Money.of(BigDecimal("3.50")) },
            Quantity::class to { name ->
                if (name == "current") quantities("40.5", "12") else quantities("7.25", "3.5")
            },
            UUID::class to { name -> uuid("${name}true") to uuid("${name}false") },
            LocalDate::class to { _ -> LocalDate.of(2026, 11, 20) to LocalDate.of(2026, 11, 21) },
            LocalDateTime::class to { _ -> LocalDateTime.of(2026, 11, 20, 8, 30) to LocalDateTime.of(2026, 11, 21, 8, 30) },
            LocalTime::class to { _ -> LocalTime.of(7, 0) to LocalTime.of(16, 30) },
            Instant::class to { _ -> Instant.parse("2026-11-20T11:30:00Z") to Instant.parse("2026-11-21T11:30:00Z") },
            ZoneId::class to { _ -> ZoneOffset.ofHours(-3) to ZoneOffset.ofHours(0) },
        )

        private fun quantities(yes: String, no: String) = Quantity.of(BigDecimal(yes)) to Quantity.of(BigDecimal(no))

        private fun uuid(seed: String) = UUID.nameUUIDFromBytes(seed.toByteArray())

        /** [bound] vale também dentro dos argumentos: o `List<T>` de um `Page<PartEntry>` é uma lista de `PartEntry`. */
        private fun of(declared: KType, name: String, depth: Int, bound: Map<KClassifier, KType>): Any? {
            val type = bound[declared.classifier] ?: declared
            // Um parâmetro de tipo sem argumento (a própria classe genérica) recebe um texto.
            val kind = type.classifier as? KClass<*> ?: String::class
            scalars[kind]?.let { sample -> return sample(name).let { (yes, no) -> if (flag) yes else no } }
            return when {
                kind.java.isEnum -> kind.java.enumConstants.let { if (flag) it.first() else it.last() }
                kind == List::class || kind == Collection::class -> listOf(argument(type, 0, name, depth, bound))
                kind == Set::class -> setOf(argument(type, 0, name, depth, bound))
                kind == Map::class -> mapOf(argument(type, 0, name, depth, bound) to argument(type, 1, name, depth, bound))
                kind == Pair::class -> argument(type, 0, name, depth, bound) to argument(type, 1, name, depth, bound)
                else -> build(kind, depth + 1, kind.typeParameters.zip(type.arguments.mapNotNull { it.type }).toMap())
            }
        }
    }
}
