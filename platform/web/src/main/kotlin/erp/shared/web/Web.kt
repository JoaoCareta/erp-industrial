package erp.shared.web

import erp.shared.kernel.Actor
import erp.shared.kernel.Caps
import erp.shared.kernel.DomainError
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.forbidden
import org.slf4j.LoggerFactory
import org.springframework.dao.DuplicateKeyException
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.validation.BindException
import org.springframework.web.bind.ServletRequestBindingException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import tools.jackson.databind.JsonNode
import java.util.Optional

/**
 * Corpo de erro do contrato (`ValidationError`): a mensagem segue para a interface na língua da fábrica, como frase com ponto
 * final ([Text.sentence]).
 */
data class ErrorBody(val error: String?)

private fun refusal(message: String?) = ErrorBody(message?.let(Text::sentence))

/** Traduz as falhas do domínio para HTTP. O domínio não conhece status nem cabeçalhos. */
@RestControllerAdvice
class ErrorHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(DomainError::class)
    fun domain(error: DomainError): ResponseEntity<ErrorBody> = when (error) {
        is DomainError.Invalid -> ResponseEntity.status(HttpStatus.BAD_REQUEST).body(refusal(error.message))
        is DomainError.NotFound -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(refusal(error.message))
        is DomainError.Conflict -> ResponseEntity.status(HttpStatus.CONFLICT).body(refusal(error.message))
        is DomainError.Unavailable -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(refusal(error.message))
        // A negativa não revela se a unidade, o recurso ou a ação existem.
        is DomainError.Forbidden -> ResponseEntity.status(HttpStatus.FORBIDDEN).build()
    }

    /**
     * Entradas malformadas detectadas por bibliotecas, como uma conversão de texto em número, também nos filtros que a
     * rota recebe num objeto, ou o parâmetro de consulta que falta. A mensagem é fixa: o texto da biblioteca (`No enum
     * constant…`, `Invalid UUID string…`) expõe detalhes internos.
     */
    @ExceptionHandler(
        IllegalArgumentException::class,
        HttpMessageNotReadableException::class,
        MethodArgumentTypeMismatchException::class,
        BindException::class,
        ServletRequestBindingException::class,
    )
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun invalid() = refusal(INVALID_INPUT)

    /**
     * Rede de segurança: a chave única que a regra do domínio não previu é um conflito, e não um erro do servidor. A
     * mensagem é fixa, sem a chave nem o valor que o banco cita.
     */
    @ExceptionHandler(DuplicateKeyException::class)
    fun duplicate(): ResponseEntity<ErrorBody> = ResponseEntity.status(HttpStatus.CONFLICT).body(refusal(DUPLICATE))

    /**
     * O banco não deu a trava, por impasse ou pela espera que se esgotou, e a transação do comando foi desfeita inteira: nada
     * foi gravado, e repetir é seguro. O aviso no log mostra qual comando esperava, para uma ordem de travas nova não passar
     * despercebida (ADR 0010).
     */
    @ExceptionHandler(PessimisticLockingFailureException::class)
    fun locked(error: PessimisticLockingFailureException): ResponseEntity<ErrorBody> {
        log.warn("O banco não deu a trava e desfez a transação", error)
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(refusal(LOCKED))
    }

    private companion object {
        const val INVALID_INPUT = "Dados inválidos"
        const val DUPLICATE = "Já existe um cadastro com esses dados"
        const val LOCKED = "Outra pessoa está gravando os mesmos dados; tente de novo"
    }
}

/** Conta autenticada da requisição corrente. */
fun currentActor(): Actor {
    val jwt = SecurityContextHolder.getContext().authentication?.principal as? Jwt ?: forbidden()
    return Actor(jwt.issuer.toString(), jwt.subject)
}

/** Lê um inteiro JSON estrito: rejeita texto, frações e valores fora de [minimum]..[maximum]. */
fun JsonNode.integerAtLeast(
    minimum: Int,
    message: String = "Informe um número inteiro a partir de $minimum",
    maximum: Int = Caps.UNITS,
): Int {
    ensure(isIntegralNumber && canConvertToInt() && intValue() in minimum..maximum) { message }
    return intValue()
}

/**
 * Inteiro de um PATCH em que `null` limpa o campo: ausente devolve nulo, `null` devolve o [Optional] vazio, e o número
 * precisa ser inteiro e caber em [Long].
 */
fun JsonNode.clearableLong(key: String, message: String): Optional<Long>? {
    val value = get(key) ?: return null
    if (value.isNull) return Optional.empty()
    ensure(value.isIntegralNumber && value.canConvertToLong()) { message }
    return Optional.of(value.longValue())
}

/** O corpo é um objeto JSON não vazio só com os [fields] aceitos. */
fun JsonNode.allow(vararg fields: String) =
    ensure(isObject && !isEmpty && propertyNames().all { it in fields }) { "Confira os campos informados" }

/** Texto de um PATCH: o membro ausente devolve nulo; outro tipo recusa com [message]. */
fun JsonNode.optionalText(key: String, message: String): String? = get(key)?.let {
    ensure(it.isString) { message }
    it.stringValue()
}

/** Como [optionalText], para um booleano. */
fun JsonNode.optionalBoolean(key: String, message: String): Boolean? = get(key)?.let {
    ensure(it.isBoolean) { message }
    it.booleanValue()
}

/** Lê um decimal enviado como texto JSON, como exige o contrato para quantidades e valores. */
fun JsonNode.decimalText(message: String): String {
    ensure(isString) { message }
    return stringValue()
}

/** Como [decimalText], para um campo opcional: ausente ou `null` no JSON vira nulo. */
fun JsonNode?.optionalDecimalText(message: String): String? = this?.takeUnless { it.isNull }?.decimalText(message)

/**
 * Decimal positivo digitado, enviado como texto com até 12 inteiros e duas casas (ADR 0016); negativo bem formado recebe
 * [positive], como o zero.
 */
fun JsonNode.positiveDecimal(format: String, positive: String): java.math.BigDecimal {
    val text = decimalText(format)
    ensure(!(text.startsWith("-") && erp.shared.kernel.DecimalText.matches(text.drop(1)))) { positive }
    val value = erp.shared.kernel.DecimalText.parse(text) { format }
    ensure(value.signum() > 0) { positive }
    return value
}

/** Decimal com sinal e diferente de zero, como texto com até 12 inteiros e duas casas: o ajuste de material. */
fun JsonNode.nonZeroDecimal(format: String, zero: String): java.math.BigDecimal {
    val text = decimalText(format)
    val value = erp.shared.kernel.DecimalText.parse(text.removePrefix("-")) { format }
    ensure(value.signum() != 0) { zero }
    return if (text.startsWith("-")) value.negate() else value
}

/** Decimal digitado, zero ou mais, como texto com até 12 inteiros e duas casas (ADR 0016); fora do formato, [format]. */
fun JsonNode.typedDecimal(format: String): java.math.BigDecimal = erp.shared.kernel.DecimalText.parse(decimalText(format)) { format }

/** Item `{materialId, quantity}` de uma lista de material: o material e a quantidade ainda por ler; sem os dois, [message]. */
fun JsonNode.materialItem(message: String): Pair<java.util.UUID, JsonNode> {
    val id = get("materialId")?.takeIf { it.isString }?.let { runCatching { java.util.UUID.fromString(it.stringValue()) }.getOrNull() }
    return erp.shared.kernel.ensureNotNull(id?.let { material -> get("quantity")?.let { material to it } }) { message }
}

/**
 * O campo que virou lista e ainda aceita o objeto único da versão anterior: o array passa cada item por [item]; o objeto,
 * por [single]. Ausente ou `null`, a lista vazia e nenhum objeto.
 */
fun <T, S> JsonNode?.listOrSingle(item: (JsonNode) -> T, single: (JsonNode) -> S): Pair<List<T>, S?> {
    val node = this?.takeUnless { it.isNull } ?: return emptyList<T>() to null
    return if (node.isArray) node.values().map(item) to null else emptyList<T>() to single(node)
}

/** Quantidade de material de uma entrada no estoque. */
fun JsonNode.materialQuantity() = positiveDecimal("Informe uma quantidade com até duas casas decimais", "Informe uma quantidade positiva")
