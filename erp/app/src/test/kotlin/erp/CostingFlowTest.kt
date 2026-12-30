package erp

import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.*
import tools.jackson.databind.JsonNode
import java.util.UUID

/** Custos: a taxa das etapas, o canal e o preço que falta. */
@SpringBootTest
@AutoConfigureMockMvc
class CostingFlowTest : OrderScenario() {
    @Test fun costsApplyEachStageRateAndChannelPercentages() {
        val material = plate()
        publish(material to "1", times = mapOf("Corte" to 6.toBigDecimal(), "Montagem" to 3.toBigDecimal()))
        put(
            "/api/units/$plant/purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to material,
                "unitId" to unit,
                "quantity" to "10",
                "amount" to "120",
                "date" to "2026-11-27",
                "supplier" to "Fornecedor",
            ),
        )
        val path = "/api/units/$plant/costs/products/$product/versions/1/simulation"
        val body = mapOf(
            "method" to "average",
            "stages" to listOf(
                mapOf("name" to "Corte", "minutes" to "6", "rate" to "60"),
                mapOf("name" to "Montagem", "minutes" to "3", "rate" to "40"),
            ),
            "external" to "0",
            "channel" to "Loja",
            "commission" to "10",
            "tax" to "5",
            "margin" to "25",
        )
        fun simulate(input: Any, status: Int): JsonNode {
            val r = mvc.post(path) {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(input)
            }.andReturn().response
            assertEquals(status, r.status, r.contentAsString)
            return json.readTree(r.contentAsString.ifEmpty { "null" })
        }
        val result = simulate(body, 200)
        assertEquals("20.00", result["direct"].stringValue())
        assertEquals("33.33", result["price"].stringValue())
        simulate(body + ("margin" to "85"), 400)
        // ADR 0016: comissão, imposto e margem digitados têm no máximo duas casas.
        assertEquals("Informe no máximo 2 casas decimais.", simulate(body + ("commission" to "10.125"), 400)["error"].stringValue())
    }

    @Test fun costsUsePublishedTimesAndRoundAfterSumming() {
        val piece = PieceLine(
            wheel,
            2,
            listOf(cutStep(3.toBigDecimal(), 10, "Corte"), RouteStep("Pintura")),
            stageMinutes = mapOf("Pintura" to "0.3".toBigDecimal()),
        )
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(piece), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Engenharia"))
        val estimate = mapOf(
            "method" to "average",
            "stages" to piece.steps.map { mapOf("name" to it.name, "rate" to "1", "minutes" to "999") },
            "external" to "0",
            "channel" to "Loja",
            "tax" to "0",
            "margin" to "0",
            "commission" to "0",
        )
        val response = mvc.post("/api/units/$plant/costs/products/$product/versions/1/simulation") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(estimate)
        }.andReturn().response
        assertEquals(200, response.status)
        val quote = json.readTree(response.contentAsString)
        assertEquals(listOf("0.3", "0.3"), quote["stages"].toList().map { it["minutes"].stringValue() })
        assertEquals("0.01", quote["labor"].stringValue())
        assertEquals("0.01", quote["price"].stringValue())
    }

    @Test fun costingReadsTheRoutingStagesAndValuesOnlyOrdersThatSupplyAnIntermediate() {
        publish()
        val costs = "/api/units/$plant/costs"
        assertEquals(listOf("Corte", "Montagem"), get("$costs/products/$product/versions/1/stages").toList().map { it.stringValue() })
        get("$costs/products/$product/versions/2/stages", 404)
        val id = UUID.randomUUID()
        put("$base/$id", command())
        val notIntermediate = "A OS não abastece um intermediário."
        assertEquals(notIntermediate, get("$costs/internal-orders/$id", 404)["error"].stringValue())
        val estimate = mapOf("unitCost" to "1.00", "source" to "Ensaio")
        assertEquals(notIntermediate, put("$costs/internal-orders/$id/estimate", estimate, 404)["error"].stringValue())
    }

    @Test fun costingDistinguishesMissingPurchasesFromZeroCosts() {
        val material = plate()
        publish(material to "0.5", times = mapOf("Corte" to 3.toBigDecimal()))
        val root = "/api/units/$plant/costs"
        assertEquals(1, get("$root/products").size())
        val path = "$root/products/$product/versions/1"
        assertEquals(2, get("$path/stages").size())
        val stages =
            listOf(mapOf("name" to "Montagem", "minutes" to "0", "rate" to "0"), mapOf("name" to "Corte", "minutes" to "3", "rate" to "10"))
        val body = mapOf(
            "method" to "last",
            "channel" to "Loja",
            "commission" to "3",
            "tax" to "0",
            "margin" to "10",
            "external" to "0",
            "stages" to stages,
        )
        fun simulate(data: Any, status: Int): JsonNode {
            val r = mvc.post("$path/simulation") {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(data)
            }.andReturn().response
            assertEquals(status, r.status, r.contentAsString)
            return json.readTree(r.contentAsString.ifEmpty { "null" })
        }
        assertTrue(simulate(body, 200)["direct"].isNull)
        for (change in listOf(
            mapOf("method" to "other"),
            mapOf("stages" to emptyList<Any>()),
            mapOf("channel" to ""),
            mapOf("channel" to "x".repeat(121)),
            mapOf("commission" to "-1"),
        )) {
            simulate(body + change, 400)
        }
        // A compra de valor zero é recusada (decisão de 11/12): o custo zero conhecido vem do preço digitado.
        put(
            "/api/units/$plant/purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to material,
                "unitId" to unit,
                "quantity" to "1",
                "amount" to "0",
                "date" to "2026-11-27",
                "supplier" to "Fornecedor",
            ),
            400,
        )
        assertTrue(simulate(body, 200)["direct"].isNull)
        put("/api/units/$plant/purchases/prices/$material", mapOf("unitId" to unit, "unitPrice" to "0"))
        assertEquals("0.50", simulate(body, 200)["direct"].stringValue())
    }
}
