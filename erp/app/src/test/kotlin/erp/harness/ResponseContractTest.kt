package erp.harness

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletResponse
import tools.jackson.databind.ObjectMapper

/** O caso errado de cada regra do [ResponseContract], que confere as respostas de verdade ao fim de cada classe da integração. */
@Tag("unit")
class ResponseContractTest {
    private val documented = ResponseContract.Documented(ObjectMapper().readTree(CONTRACT))

    private fun deviations(body: String, status: Int = 200, uri: String = "/api/items/7", type: String? = "application/json") =
        MockHttpServletResponse().run {
            this.status = status
            contentType = type
            writer.write(body)
            documented.deviations("GET", uri, this).map { it.removePrefix("GET /api/items/{id} ($status) ") }
        }

    private fun item(vararg changed: Pair<String, String?>) = (GOOD + changed).filterValues { it != null }.entries
        .joinToString(",", "{", "}") { (name, value) -> "\"$name\":$value" }

    @Test fun theDocumentedResponsePasses() {
        assertEquals(emptyList<String>(), deviations(item()))
        assertEquals(emptyList<String>(), deviations(item("note" to "null", "owner" to "null", "counts" to """{"a":1}""")))
        assertEquals(emptyList<String>(), deviations(item("step" to "\"Corte\"")) + deviations(item("step" to """{"name":"Corte"}""")))
        assertEquals(emptyList<String>(), deviations("", 403, type = null))
        assertEquals(emptyList<String>(), deviations("", 401, "/api/fora-do-contrato", null))
    }

    @Test fun theWrongStatusOrBodyFails() {
        assertEquals(listOf("status fora do contrato"), deviations("", 404))
        assertEquals(listOf("""corpo que o contrato não tem: {"error":"x"}"""), deviations("""{"error":"x"}""", 403))
        assertEquals(listOf("corpo do tipo text/plain fora do contrato"), deviations(item(), type = "text/plain"))
        assertEquals(listOf("corpo do tipo null fora do contrato"), deviations("", type = null))
    }

    @Test fun theBodyOutsideTheSchemaFails() {
        val wrong = mapOf(
            item("name" to null) to "corpo.name: campo obrigatório ausente",
            item("id" to null) to "corpo.id: campo obrigatório ausente",
            item("name" to "null") to "corpo.name: nulo onde o contrato não aceita",
            item("name" to "1") to """corpo.name: fora de type "string": 1""",
            item("amount" to "1.5") to """corpo.amount: fora de type "integer": 1.5""",
            item("amount" to "-1") to "corpo.amount: fora de minimum 0: -1",
            item("amount" to "3000000000") to """corpo.amount: fora de format "int32": 3000000000""",
            item("kind" to "\"other\"") to """corpo.kind: fora de enum ["one"]: "other"""",
            item("id" to "\"7\"") to """corpo.id: fora de format "uuid": "7"""",
            item("price" to "\"1,5\"") to """corpo.price: fora de pattern "^[0-9.]+$": "1,5"""",
            item("extra" to "1") to "corpo.extra: campo fora do contrato",
            item("owner" to """{"name":"A","age":1}""") to "corpo.owner.age: campo fora do contrato",
            item("tags" to """["a",1]""") to """corpo.tags[]: fora de type "string": 1""",
            item("step" to "1") to """corpo.step: fora de type "object": 1""",
            item("counts" to """{"a":"1"}""") to """corpo.counts.*: fora de type "integer": "1"""",
        )
        assertEquals(wrong.values.map(::listOf), wrong.keys.map { deviations(it) })
    }

    /** A palavra que ninguém confere, como o `type` em lista do OpenAPI 3.1, reprova em vez de passar calada. */
    @Test fun theSchemaWordNobodyChecksFails() {
        assertEquals(listOf("""corpo.odd: palavra do esquema que o harness não confere: [anyOf]"""), deviations(item("odd" to "1")))
        assertEquals(listOf("""corpo.listed: fora de type ["string","null"]: "a""""), deviations(item("listed" to "\"a\"")))
    }

    /** ADR 0023: os campos do corte antigo só saem na versão publicada, como foi gravada; o rascunho sai no formato de hoje. */
    @Test fun onlyThePublishedVersionCarriesTheOldCut() {
        val real = ResponseContract.Documented(ObjectMapper().readTree(RepoFiles.doc("openapi.json")))
        val id = "00000000-0000-4000-8000-000000000001"
        fun sheet(step: String, input: String = "", cut: String = "") =
            """{"inputs":[{"materialId":"$id","unitId":"$id","perPiece":1$input}],"steps":[$step]$cut}"""
        fun fields(uri: String, body: String) = MockHttpServletResponse().run {
            contentType = "application/json"
            writer.write(body)
            real.deviations("GET", "/api/units/$id/parts/$id/$uri", this).map { it.substringAfter("(200) ") }
        }
        fun draft(sheet: String) = fields("draft", """{"savedAt":null,"draft":{"id":"$id","revision":1,"sheet":$sheet}}""")
        val today = sheet("""{"name":"Corte"}""")
        val old = listOf(
            sheet("\"Corte\""),
            sheet("""{"name":"Corte","cutting":true}"""),
            sheet("""{"name":"Corte"}""", input = ""","plate":true"""),
            sheet("""{"name":"Corte"}""", cut = ""","piecesPerPlate":33"""),
        )
        assertEquals(emptyList<String>(), draft(today))
        assertEquals(
            listOf(
                """corpo.draft.sheet.steps[]: fora de type "object": "Corte"""",
                "corpo.draft.sheet.steps[].cutting: campo fora do contrato",
                "corpo.draft.sheet.inputs[].plate: campo fora do contrato",
                "corpo.draft.sheet.piecesPerPlate: campo fora do contrato",
            ),
            old.flatMap(::draft),
        )
        val item = """{"id":"$id","kind":"part","value":{"code":"A","name":"A","dimension":"","active":true}}"""
        val version = """{"kind":"part","version":1,"publishedAt":"2026-12-08T10:00:00Z","part":$item,"materials":[],"sheet":"""
        assertEquals(emptyList<String>(), (old + today).flatMap { fields("versions/1", "$version$it}") })
    }

    private companion object {
        val GOOD = mapOf("id" to "\"00000000-0000-4000-8000-000000000001\"", "name" to "\"Placa\"")

        val CONTRACT = """
            {"paths": {"/api/items/{id}": {"get": {"responses": {
              "200": {"content": {"application/json": {"schema": {"${'$'}ref": "#/components/schemas/Item"}}}},
              "403": {"description": "Sem acesso"}
            }}}},
            "components": {"schemas": {
              "Named": {"type": "object", "required": ["name"], "properties": {"name": {"type": "string"}}},
              "Item": {"allOf": [{"${'$'}ref": "#/components/schemas/Named"}, {"type": "object", "required": ["id"], "properties": {
                "id": {"type": "string", "format": "uuid"},
                "amount": {"type": "integer", "format": "int32", "minimum": 0},
                "kind": {"type": "string", "enum": ["one"]},
                "price": {"type": "string", "pattern": "^[0-9.]+${'$'}"},
                "note": {"type": "string", "nullable": true},
                "owner": {"allOf": [{"${'$'}ref": "#/components/schemas/Named"}], "nullable": true},
                "tags": {"type": "array", "items": {"type": "string"}},
                "counts": {"type": "object", "additionalProperties": {"type": "integer"}},
                "step": {"oneOf": [{"type": "string"}, {"${'$'}ref": "#/components/schemas/Named"}]},
                "odd": {"anyOf": [{"type": "integer"}]},
                "listed": {"type": ["string", "null"]}
              }}]}
            }}}
        """
    }
}
