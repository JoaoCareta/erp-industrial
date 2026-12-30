package erp.harness

import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Confere um JSON contra um esquema do `docs/openapi.json` (OpenAPI 3.0.3), só com as palavras que as nossas respostas usam.
 * É mais estrito que o JSON Schema num ponto: o campo que o esquema não declara reprova, a não ser num mapa
 * (`additionalProperties` com esquema). A palavra que ninguém confere reprova também, para não passar calada.
 */
class OpenApiSchema(private val contract: JsonNode) {
    /** O que [value] tem de diferente de [schema]; [at] é o lugar no corpo, com `[]` no lugar do índice da lista. */
    fun deviations(schema: JsonNode, value: JsonNode, at: String = "corpo"): List<String> {
        val parts = parts(schema, value)
        val unknown = parts.flatMap { it.propertyNames() }.filter { it !in RULES && it !in READ_WITH_OTHERS }.distinct()
        return when {
            unknown.isNotEmpty() -> listOf("$at: palavra do esquema que o harness não confere: $unknown")
            value.isNull -> if (parts.first().flag("nullable")) emptyList() else listOf("$at: nulo onde o contrato não aceita")
            else -> parts.mapNotNull { broken(it, value, at) }.ifEmpty { inside(parts, value, at) }
        }
    }

    /**
     * O esquema, os do `allOf` dele e, do `oneOf`, o primeiro que serve a [value] (ou o último, que diz o que falta), com cada
     * `$ref` trocado pelo que ele aponta: o objeto é a soma de todos.
     */
    private fun parts(schema: JsonNode, value: JsonNode): List<JsonNode> {
        val target = schema["\$ref"]?.stringValue()
        if (target == null) {
            val choices = schema["oneOf"].listed()
            val chosen = choices.firstOrNull { deviations(it, value).isEmpty() } ?: choices.lastOrNull()
            return listOf(schema) + (schema["allOf"].listed() + listOfNotNull(chosen)).flatMap { parts(it, value) }
        }
        return parts(contract.at(target.removePrefix("#")).also { check(it.isObject) { "Referência OpenAPI ausente: $target" } }, value)
    }

    private fun broken(schema: JsonNode, value: JsonNode, at: String): String? =
        RULES.entries.firstOrNull { (word, holds) -> schema.has(word) && !holds(schema, value) }
            ?.let { "$at: fora de ${it.key} ${schema[it.key]}: ${value.toString().take(SHOWN)}" }

    private fun inside(parts: List<JsonNode>, value: JsonNode, at: String): List<String> = when {
        value.isArray -> parts.mapNotNull { it["items"] }.flatMap { item -> value.flatMap { deviations(item, it, "$at[]") } }
        value.isObject -> missing(parts, value, at) + value.properties().flatMap { (name, inner) -> member(parts, name, inner, at) }
        else -> emptyList()
    }

    private fun missing(parts: List<JsonNode>, value: JsonNode, at: String) = parts.flatMap { it["required"].listed() }
        .map(JsonNode::stringValue).filterNot(value::has).map { "$at.$it: campo obrigatório ausente" }

    private fun member(parts: List<JsonNode>, name: String, value: JsonNode, at: String): List<String> {
        val declared = parts.mapNotNull { it["properties"]?.get(name) }
        if (declared.isNotEmpty()) return declared.flatMap { deviations(it, value, "$at.$name") }
        val mapped = parts.mapNotNull { it["additionalProperties"] }.filter(JsonNode::isObject)
        return if (mapped.isEmpty()) listOf("$at.$name: campo fora do contrato") else mapped.flatMap { deviations(it, value, "$at.*") }
    }

    private companion object {
        const val SHOWN = 80

        /** As palavras que [deviations] lê junto com outra, e as que só descrevem. */
        val READ_WITH_OTHERS = setOf(
            "allOf", "oneOf", "nullable", "properties", "required", "additionalProperties", "items", "exclusiveMinimum",
            "exclusiveMaximum", "description", "example", "default",
        )

        val TYPES: Map<String, (JsonNode) -> Boolean> = mapOf(
            "string" to JsonNode::isString,
            "integer" to JsonNode::isIntegralNumber,
            "number" to JsonNode::isNumber,
            "boolean" to JsonNode::isBoolean,
            "array" to JsonNode::isArray,
            "object" to JsonNode::isObject,
        )

        val FORMATS: Map<String, (JsonNode) -> Boolean> = mapOf(
            "uuid" to { value -> reads(value, UUID::fromString) },
            "date" to { value -> reads(value, LocalDate::parse) },
            "date-time" to { value -> reads(value, OffsetDateTime::parse) },
            "int32" to JsonNode::canConvertToInt,
            "int64" to JsonNode::canConvertToLong,
        )

        /** Cada palavra com a regra dela, na ordem em que o desvio aparece; a que não serve ao tipo do valor passa. */
        val RULES: Map<String, (JsonNode, JsonNode) -> Boolean> = linkedMapOf(
            "type" to { schema, value -> TYPES[schema["type"].asString("")]?.invoke(value) == true },
            "format" to { schema, value -> FORMATS[schema["format"].asString("")]?.invoke(value) == true },
            "enum" to { schema, value -> value in schema["enum"] },
            "pattern" to { schema, value -> Regex(schema["pattern"].stringValue()).containsMatchIn(value.stringValue()) },
            "minLength" to { schema, value -> value.stringValue().length >= schema["minLength"].intValue() },
            "maxLength" to { schema, value -> value.stringValue().length <= schema["maxLength"].intValue() },
            "minItems" to { schema, value -> value.size() >= schema["minItems"].intValue() },
            "maxItems" to { schema, value -> value.size() <= schema["maxItems"].intValue() },
            "minimum" to { schema, value -> compared(value, schema, "minimum") >= if (schema.flag("exclusiveMinimum")) 1 else 0 },
            "maximum" to { schema, value -> compared(value, schema, "maximum") <= if (schema.flag("exclusiveMaximum")) -1 else 0 },
            "multipleOf" to { schema, value ->
                value.decimalValue().remainder(schema["multipleOf"].decimalValue()).compareTo(BigDecimal.ZERO) == 0
            },
        )

        fun compared(value: JsonNode, schema: JsonNode, word: String) = value.decimalValue().compareTo(schema[word].decimalValue())

        fun JsonNode.flag(word: String) = this[word]?.booleanValue() == true

        fun JsonNode?.listed(): List<JsonNode> = this?.toList().orEmpty()

        fun reads(value: JsonNode, parse: (String) -> Any) = runCatching { parse(value.stringValue()) }.isSuccess
    }
}
