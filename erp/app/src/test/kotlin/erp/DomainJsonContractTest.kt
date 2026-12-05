package erp

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import erp.harness.RepoFiles
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.api.MovementKind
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
 * Retrato do JSON de cada classe de dados do domínio e do núcleo, montada duas vezes com valores de exemplo (booleanos
 * verdadeiros e depois falsos). Uma propriedade renomeada, removida ou calculada de outro jeito muda o retrato: a mudança
 * de contrato tem de ser intencional. Para aceitar a nova forma, apague `contract/domain-json.txt` e rode o teste de novo.
 */
@Tag("unit")
class DomainJsonContractTest {
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    private val classes = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("erp")
        .filter { it.packageName.endsWith(".domain") || it.packageName == "erp.shared.kernel" }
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
            check(depth < 5) { "aninhamento profundo demais em ${type.simpleName}" }
            type.objectInstance?.let { return it }
            if (type.isSealed) return build(type.sealedSubclasses.first(), depth + 1)
            val constructor = type.primaryConstructor ?: error("sem construtor primário em ${type.simpleName}")
            constructor.isAccessible = true
            return constructor.callBy(
                constructor.parameters.associateWith {
                    val name = it.name.orEmpty()
                    pinned[type to name]?.takeUnless { flag } ?: of(bound[it.type.classifier] ?: it.type, name, depth)
                },
            )
        }

        private fun argument(type: KType, index: Int, name: String, depth: Int) =
            of(type.arguments[index].type ?: error("projeção estrela em $name"), name, depth)

        @Suppress("CyclomaticComplexMethod")
        private fun of(type: KType, name: String, depth: Int): Any? {
            // Um parâmetro de tipo sem argumento (a própria classe genérica) recebe um texto.
            val kind = type.classifier as? KClass<*> ?: String::class
            return when {
                kind == String::class -> if (flag) "$name-a" else "$name-b"
                kind == Int::class -> if (flag) 7 else 3
                kind == Long::class -> if (flag) 7L else 3L
                kind == Double::class -> if (flag) 7.5 else 3.5
                kind == Boolean::class -> flag
                kind == BigDecimal::class -> BigDecimal(if (flag) "7.25" else "3.50")
                kind == Money::class -> Money.of(BigDecimal(if (flag) "7.25" else "3.50"))
                kind == Quantity::class -> Quantity.of(BigDecimal(if (flag) "7.25" else "3.5"))
                kind == UUID::class -> UUID.nameUUIDFromBytes("$name$flag".toByteArray())
                kind == LocalDate::class -> LocalDate.of(2026, 11, if (flag) 20 else 21)
                kind == LocalDateTime::class -> LocalDateTime.of(2026, 11, if (flag) 20 else 21, 8, 30)
                kind == Instant::class -> Instant.parse(if (flag) "2026-11-20T11:30:00Z" else "2026-11-21T11:30:00Z")
                kind == ZoneId::class -> ZoneOffset.ofHours(if (flag) -3 else 0)
                kind.java.isEnum -> kind.java.enumConstants.let { if (flag) it.first() else it.last() }
                kind == List::class || kind == Collection::class -> listOf(argument(type, 0, name, depth))
                kind == Set::class -> setOf(argument(type, 0, name, depth))
                kind == Map::class -> mapOf(argument(type, 0, name, depth) to argument(type, 1, name, depth))
                kind == Pair::class -> argument(type, 0, name, depth) to argument(type, 1, name, depth)
                else -> build(kind, depth + 1, kind.typeParameters.zip(type.arguments.mapNotNull { it.type }).toMap())
            }
        }
    }
}
