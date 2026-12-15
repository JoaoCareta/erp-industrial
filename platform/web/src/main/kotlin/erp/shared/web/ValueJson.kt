package erp.shared.web

import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Shown
import erp.shared.kernel.StepParameter
import erp.shared.kernel.plain
import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.core.StreamReadConstraints
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.ser.std.ToStringSerializer
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * `Money` e `Quantity` trafegam como texto decimal, para não perder precisão no navegador; a `Quantity` gravada assim num
 * JSON (os materiais da OS) volta pelo mesmo texto. Enums trafegam pelo `toString`, que nos enums `Keyed` é a chave
 * estável do contrato (as entradas Kotlin ficam em maiúsculas). Numa rota, o controlador recebe o texto e chama o `parse`
 * do enum: a conversão do Spring aceitaria também o nome da constante.
 */
@Configuration
class ValueJson {
    @Bean
    fun kernelValues(): SimpleModule = SimpleModule("kernel-values")
        .addSerializer(Money::class.java, ToStringSerializer.instance)
        .addSerializer(Quantity::class.java, ToStringSerializer.instance)
        .addDeserializer(Quantity::class.java, QuantityText)
        .addDeserializer(RouteStep::class.java, RouteStepText)
        .addSerializer(Shown::class.java, ShownText)

    @Bean
    fun keyedEnums() = JsonMapperBuilderCustomizer { it.keyedEnums() }

    /** Número quebrado em campo inteiro ("a cada 4.5 peças") é recusado com 400; o padrão do Jackson o cortaria para 4. */
    @Bean
    fun wholeNumbers() = JsonMapperBuilderCustomizer { it.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT) }
}

/**
 * Liga os [READ_LIMITS] (auditoria 2.13) antes de qualquer bean. O Spring cria a fábrica do `JsonMapper` antes de ler os
 * personalizadores, e um bean que pede o mapper cedo (o `KeycloakDirectory` vem antes na varredura) o faria nascer sem
 * eles; um pós-processador da fábrica de beans roda antes de todos.
 */
@Component
class ReadLimits : BeanFactoryPostProcessor {
    override fun postProcessBeanFactory(beanFactory: ConfigurableListableBeanFactory) =
        StreamReadConstraints.overrideDefaultStreamReadConstraints(READ_LIMITS)
}

/** O real com o sinal do negativo antes do símbolo: `R$ 1.234,50` e `-R$ 24,62`, como a tela escreve. */
private const val REAIS = "R$ #,##0.00;-R$ #,##0.00"
private val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

/** Escreve o campo mostrado em português: `R$ 1.234,50`, `12,5%`, um rótulo da tela ou o próprio texto. */
object ShownText : ValueSerializer<Shown>() {
    fun text(value: Shown): String = when (value) {
        is Shown.Reais -> DecimalFormat(REAIS, DecimalFormatSymbols(PT_BR)).format(value.money.amount)
        is Shown.Percent -> value.points.plain().replace('.', ',') + "%"
        is Shown.Plain -> value.text
        is Shown.Account -> if (value.removed) "${value.name} (Removido)" else value.name
        Shown.Finished -> "Concluído"
        is Shown.ContractUnit -> if (value.kit) "kit" else "peça"
        is Shown.Reach -> value.sectors?.joinToString(", ") ?: "Toda a unidade"
        is Shown.Granted -> value.actions.joinToString(", ").ifBlank { "Sem acesso" }
        is Shown.Label -> label(value)
    }

    private fun label(value: Shown.Label) = when (value) {
        Shown.Label.Count -> "Quantidade"
        Shown.Label.Product -> "Produto"
        Shown.Label.Responsible -> "Responsável"
        Shown.Label.EstimatedCost -> "Custo unitário estimado"
        is Shown.Label.ReferencePrice -> "Preço de referência · ${value.channel}"
        is Shown.Label.Commission -> "Comissão · ${value.channel}"
    }

    override fun serialize(value: Shown, gen: JsonGenerator, context: SerializationContext) {
        gen.writeString(text(value))
    }
}

/** Lê a quantidade do texto decimal que o `ToStringSerializer` escreveu. */
object QuantityText : ValueDeserializer<Quantity>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Quantity = Quantity.of(ctxt.readValue(p, BigDecimal::class.java))
}

/** Lê a etapa do roteiro: o texto do formato antigo (só o nome) ou o objeto novo. */
object RouteStepText : ValueDeserializer<RouteStep>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): RouteStep {
        val node = ctxt.readTree(p)
        if (node.isString) return RouteStep(node.asString())
        return RouteStep(
            node.path("name").asString(""),
            node.get("sectorId")?.takeUnless { it.isNull }?.asString(),
            node.path("parameters").let { list -> List(list.size()) { ctxt.readTreeAsValue(list.get(it), StepParameter::class.java) } },
            node.path("cutting").asBoolean(false),
        )
    }
}

/** Uma foto (512 KB em base64) cabe com folga; um documento de vários megabytes ou um número de mil dígitos, não. */
val READ_LIMITS: StreamReadConstraints = StreamReadConstraints.builder()
    .maxDocumentLength(4L * 1024 * 1024)
    .maxStringLength(1024 * 1024)
    .maxNumberLength(40)
    .maxNestingDepth(64)
    .maxNameLength(256)
    .build()

fun JsonMapper.Builder.keyedEnums(): JsonMapper.Builder =
    enable(EnumFeature.WRITE_ENUMS_USING_TO_STRING, EnumFeature.READ_ENUMS_USING_TO_STRING)
