package erp

import erp.engineering.domain.Kind
import erp.outsourcing.application.LotDispatched
import erp.outsourcing.application.LotReturned
import erp.outsourcing.application.LotSupplemented
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import tools.jackson.databind.JsonNode
import java.util.UUID

/** Terceiros: a remessa por peça e a etapa que o terceiro faz. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class OutsourcingPieceFlowTest : OrderScenario() {
    /** As etapas de uma peça da OS em [order] ("$base/{id}"), como o Kanban as lê. */
    private fun stepsOf(order: String, piece: Int = 0) = get("$order/execution")["pieces"][piece]["steps"]

    /** Disponível, concluído, perdido e com terceiros de uma etapa (R1-07). */
    private fun JsonNode.counts() = listOf("available", "completed", "lost", "withPartner").map { this[it].stringValue() }

    /** Volta ao 10/10, 3.9: a lista de envios lê as OS da página de uma vez. */
    @Test fun outsourcingListReadsThePageOrdersAtOnce() {
        publish()
        val ids = (1..3).map {
            UUID.randomUUID().also { id ->
                put("$base/$id", command())
                put("$base/$id/release")
            }
        }
        val lots = ids.map { id ->
            "/api/units/$plant/outsourcing/${UUID.randomUUID()}".also { lot ->
                put(
                    lot,
                    mapOf(
                        "orderId" to id,
                        "pieceIndex" to 0,
                        "stepIndex" to 0,
                        "quantity" to 10,
                        "date" to "2026-11-27",
                        "partner" to "Pintura",
                        "unitPrice" to "2.00",
                    ),
                )
            }
        }
        val listed = get("/api/units/$plant/outsourcing")["items"].toList()
        assertEquals(
            ids.associate { it.toString() to get("$base/$it")["number"].longValue() },
            listed.associate { it["orderId"].stringValue() to it["number"].longValue() },
        )
        put("${lots[1]}/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 4, "lost" to 0, "note" to "Parcial"))
        assertEquals(listOf("390", "4", "0", "6"), stepsOf("$base/${ids[1]}")[0].counts())
    }

    /**
     * R1-07: o terceiro faz uma etapa da peça. As peças mandadas saem do disponível da etapa e as devolvidas contam como
     * concluídas nela (seguem no roteiro); nada entra no estoque de peças, e o lote guarda o serviço.
     */
    @Test fun returnsToSupplierLedgerLeaveFortyPiecesOutstanding(events: ApplicationEvents) {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command())
        put("$base/$id/release")
        val path = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        val dispatch = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "stepIndex" to 1,
            "quantity" to 100,
            "date" to "2026-11-27",
            "partner" to "Pintura",
            "unitPrice" to "2.00",
        )
        val choice = get("/api/units/$plant/outsourcing/orders").single()
        assertEquals(id.toString(), choice["id"].stringValue())
        assertEquals(listOf("Corte", "Montagem"), choice["pieces"][0]["steps"].values().map { it.stringValue() })
        // Só vai ao terceiro o que espera na etapa: nada chegou ainda à Montagem.
        val early = put(path, dispatch, 409)["error"].stringValue()
        assertEquals("Nenhuma peça espera na etapa Montagem desta OS.", early)
        put("$base/$id/reports/${UUID.randomUUID()}", work(0, 0, 400))
        val sent = put(path, dispatch)
        assertEquals("Roda · Montagem", sent["piece"].stringValue())
        put(path, dispatch)
        assertEquals(listOf("300", "0", "0", "100"), stepsOf("$base/$id")[1].counts())
        val first = "$path/returns/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-27", "returned" to 60, "lost" to 0, "note" to "Entrega parcial")
        assertEquals(40, put(first, body)["withPartner"].intValue())
        assertEquals(40, put(first, body)["withPartner"].intValue())
        assertEquals(listOf("300", "60", "0", "40"), stepsOf("$base/$id")[1].counts())
        val openService = get("/api/units/$plant/dashboard/current/outsourcing")["rows"].single()
        assertEquals("peça", openService["unit"].stringValue())
        assertEquals(40, openService["pending"].intValue())
        assertTrue(openService["lots"].single()["lotNumber"].longValue() > 0)
        assertTrue(get(parts(wheel))["history"]["items"].isEmpty)
        put("$path/returns/${UUID.randomUUID()}", body, 409)
        val partial = put("$path/returns/${UUID.randomUUID()}", body + mapOf("returned" to 35, "lost" to 5))
        assertEquals(0, partial["withPartner"].intValue())
        assertEquals(5, partial["pending"].intValue())
        assertEquals(listOf("300", "95", "5", "0"), stepsOf("$base/$id")[1].counts())
        val replacement = "$path/supplements/${UUID.randomUUID()}"
        val supply = mapOf("date" to "2026-11-28", "quantity" to 5, "note" to "Complemento")
        put(replacement, supply + ("quantity" to 6), 409)
        put(replacement, supply + ("date" to "2026-11-26"), 409)
        put(replacement, supply)
        put(replacement, supply + ("quantity" to 1), 409)
        // A reposição sai da fila da etapa: as 5 peças vão ao terceiro e voltam concluídas.
        assertEquals(listOf("295", "95", "5", "5"), stepsOf("$base/$id")[1].counts())
        val final = put("$path/returns/${UUID.randomUUID()}", body + mapOf("date" to "2026-11-28", "returned" to 5))
        assertEquals(0, final["pending"].intValue())
        assertEquals("2026-11-28", final["releasedOn"].stringValue())
        assertEquals(listOf("295", "100", "5", "0"), stepsOf("$base/$id")[1].counts())
        assertTrue(get(parts(wheel))["history"]["items"].isEmpty)
        // Fatos só quando grava: repetições e recusas não publicam.
        assertEquals(listOf(100), events.stream(LotDispatched::class.java).map { it.quantity }.toList())
        assertEquals(listOf(60 to 0, 35 to 5, 5 to 0), events.stream(LotReturned::class.java).map { it.returned to it.lost }.toList())
        assertEquals(listOf(5), events.stream(LotSupplemented::class.java).map { it.quantity }.toList())
    }

    /**
     * R1-07, o roteiro do achado: 5 kits (20 rodas) cortados; 4 vão ao terceiro na Montagem e saem do disponível dela (o
     * Kanban diz quantas estão com ele); com peças no terceiro a OS não encerra e o Corte não se estorna; a reposição sai da
     * fila da etapa, e a Montagem termina com 19 concluídas e 1 perdida, nunca acima do lote.
     */
    @Test fun thePartnerDoesOneStepOfThePieceAndTheOrderNeverGoesAboveTheLot() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        put(order, command(kits = 5))
        put("$order/release")
        val cut = UUID.randomUUID()
        put("$order/reports/$cut", work(0, 0, 20))
        val root = "/api/units/$plant/outsourcing"
        val dispatch = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "stepIndex" to 1,
            "quantity" to 21,
            "date" to "2026-11-27",
            "partner" to "Pintura",
            "unitPrice" to "1.00",
        )
        val over = put("$root/${UUID.randomUUID()}", dispatch, 409)["error"].stringValue()
        assertEquals("Quantidade acima do que espera na etapa Montagem desta OS: até 20 peças.", over)
        val lot = "$root/${UUID.randomUUID()}"
        put(lot, dispatch + ("quantity" to 4))
        val board = get("$base/kanban").single { it["orderId"].stringValue() == id.toString() }
        assertEquals(listOf("16", "0", "0", "4"), board["pieces"][0]["steps"][1].counts())
        put("$order/reports/${UUID.randomUUID()}", work(0, 1, 17), 409)
        put("$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to cut), 409)
        val closure = mapOf("reason" to "Lote encerrado")
        assertEquals("Há peças desta OS com terceiros.", put("$order/closure", closure, 409)["error"].stringValue())
        put("$lot/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 2, "lost" to 1, "note" to "Parcial"))
        put("$lot/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-11-28", "quantity" to 1, "note" to "Reposição"))
        put("$lot/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-28", "returned" to 2, "lost" to 0, "note" to "Final"))
        assertEquals(listOf("15", "4", "1", "0"), stepsOf(order)[1].counts())
        put("$order/reports/${UUID.randomUUID()}", work(0, 1, 16), 409)
        put("$order/reports/${UUID.randomUUID()}", work(0, 1, 15))
        assertEquals(listOf("0", "19", "1", "0"), stepsOf(order)[1].counts())
        assertEquals("closed", put("$order/closure", closure)["status"].stringValue())
    }

    @Test fun legacyPieceContractClosesPhysicalBalanceWithoutIssuingACompletionPayment() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        val shipment = UUID.randomUUID()
        // V43 marks existing piece contracts as paid per returned piece.
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,
            actor_subject,actor_issuer,contract_unit,release_on_completion)
            values(?,?,?,0,'Oficina anterior','2026-11-25',10,2,?,?,'piece',false)""",
            plant,
            shipment,
            order,
            account.toString(),
            System.getenv("OIDC_ISSUER"),
        )
        val path = "/api/units/$plant/outsourcing/$shipment"
        val receipt = put(
            "$path/returns/${UUID.randomUUID()}",
            mapOf("date" to "2026-11-26", "returned" to 8, "lost" to 2, "note" to "Entrega final"),
        )
        assertEquals(0, receipt["withPartner"].intValue())
        assertEquals(0, receipt["pending"].intValue())
        assertEquals("16.00", receipt["serviceOnReturned"].stringValue())
        // R1-07: o lote antigo sem etapa nem material só fecha o saldo dele; o roteiro da OS não muda.
        assertEquals(listOf("40", "0", "0", "0"), stepsOf("$base/$order")[0].counts())
        put(
            "$path/supplements/${UUID.randomUUID()}",
            mapOf("date" to "2026-11-27", "quantity" to 2, "note" to "Reposição"),
            409,
        )
        val root = "/api/units/$plant/outsourcing"
        val stored = get(root)["items"].single()
        // P5.1: busca e cursor no servidor; o lote avulso e o resumo cobrem o que a página não traz.
        assertEquals(stored, get("$root?q=ANTERIOR")["items"].single())
        assertEquals(stored, get("$root?q=" + stored["lotNumber"].longValue())["items"].single())
        assertTrue(get("$root?q=ninguem")["items"].isEmpty)
        assertTrue(get("$root?after=2000-01-01~1")["items"].isEmpty)
        assertEquals(stored, get("$root?after=2999-01-01~1")["items"].single())
        get("$root?after=x", 400)
        assertEquals(stored, get("$root/$shipment"))
        get("$root/${UUID.randomUUID()}", 404)
        val summary = get("$root/summary").single()
        assertEquals(
            listOf("piece", 1L, 10L, 8L, 0L, 2L),
            listOf(summary["contractUnit"].stringValue()) +
                listOf("lots", "planned", "delivered", "pending", "lost").map { summary[it].longValue() },
        )
        assertTrue(stored["releasedOn"].isNull)
        assertTrue(stored["supplements"].isEmpty)
        assertTrue(get("/api/units/$plant/dashboard/current/outsourcing")["rows"].isEmpty)
        assertEquals(
            "0.00",
            get("/api/units/$plant/dashboard/management/outsourcing?from=2026-11-25&until=2026-11-30")["total"].stringValue(),
        )
    }

    /** Sem `@ScopedProjection`, as gravações de Terceiros exigem da conta gerenciada a unidade inteira com todos os campos. */
    @Test fun managedOutsourcingWritesNeedTheWholeUnitWithEveryOutsourcingField() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(2))
        put("$base/$order/release")
        val clerk = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            clerk,
            group,
            System.getenv("OIDC_ISSUER"),
            clerk.toString(),
            "Expedição de terceiros",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, clerk)
        fun allow(key: String) =
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, clerk, key)
        allow("outsourcing.open")
        allow("outsourcing.write")
        val lot = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        val dispatch = mapOf(
            "orderId" to order,
            "contractUnit" to "kit",
            "date" to "2026-11-27",
            "quantity" to 1,
            "partner" to "Pintura",
            "unitPrice" to "2.00",
        )
        put(lot, dispatch, 403, user(clerk))
        allow("outsourcing.data.costs")
        put(lot, dispatch, 403, user(clerk))
        allow("outsourcing.data.prices")
        assertEquals(1, put(lot, dispatch, actor = user(clerk))["quantity"].intValue())
    }

    /** A1-41 e R1-07: o lote antigo, que fixou um material no envio, continua devolvendo para ele, sem mexer no roteiro da OS. */
    @Test fun returnedIntermediateCreditsSixExactlyOnceAndLossCreditsNothing() {
        val material = item(Kind.MATERIAL, "RODA", category, unit)
        open(material, "10")
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command())
        put("$base/$order/release")
        val key = UUID.randomUUID()
        val shipment = "/api/units/$plant/outsourcing/$key"
        put(
            shipment,
            mapOf(
                "orderId" to order,
                "pieceIndex" to 0,
                "stepIndex" to 0,
                "quantity" to 10,
                "date" to "2026-11-27",
                "partner" to "Oficina",
                "unitPrice" to "1",
            ),
        )
        db.rewritingLedger("external_shipment") {
            val legacy = "update external_shipment set material_id=?,material_unit=?,step_index=null where plant_id=? and id=?"
            db.update(legacy, material, unit, plant, key)
        }
        val receipt = "$shipment/returns/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-27", "returned" to 6, "lost" to 0, "note" to "Parcial")
        put(receipt, body)
        put(receipt, body)
        put("$shipment/returns/${UUID.randomUUID()}", body + mapOf("returned" to 0, "lost" to 4))
        balances(material, "16", "0", "16")
        assertEquals(2, get(stock(material))["movements"].size())
        assertEquals(listOf("400", "0", "0", "0"), stepsOf("$base/$order")[0].counts())
        assertTrue(get(parts(wheel))["history"]["items"].isEmpty)
    }

    @Test fun externalShipmentRejectsExcessAndConflictingReplays() {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command(kits = 2))
        val root = "/api/units/$plant/outsourcing"
        val first = "$root/${UUID.randomUUID()}"
        val input = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "stepIndex" to 0,
            "quantity" to 8,
            "date" to "2026-11-27",
            "partner" to "Empresa",
            "unitPrice" to "10",
        )
        put(first, input, 409)
        put("$base/$id/release")
        put(first, input - "pieceIndex", 400)
        assertEquals("Selecione a etapa feita pelo terceiro.", put(first, input - "stepIndex", 400)["error"].stringValue())
        put(first, input + ("contractUnit" to "metre"), 400)
        for (edit in listOf(
            mapOf("quantity" to 0),
            mapOf("pieceIndex" to -1),
            mapOf("pieceIndex" to 1),
            mapOf("stepIndex" to -1),
            mapOf("stepIndex" to 2),
            mapOf("quantity" to 1.5),
            mapOf("quantity" to 2147483648L),
            mapOf("partner" to ""),
            mapOf("partner" to "a".repeat(161)),
            mapOf("unitPrice" to "1.999"),
        )) {
            put(first, input + edit, 400)
        }
        // C4: peça da OS sem vínculo com o cadastro (OS antiga) não vai ao terceiro e fica fora das escolhas.
        val linked = db.queryForObject("select pieces from production_order where id=?", String::class.java, id)
        db.update("update production_order set pieces=json_remove(pieces,'$[0].partId') where id=?", id)
        assertEquals(
            "A peça Roda desta OS não está ligada a uma peça cadastrada: só peças do cadastro vão a terceiros.",
            put(first, input, 409)["error"].stringValue(),
        )
        fun registered() = get("$root/orders").single { it["id"].stringValue() == id.toString() }["pieces"][0]["registered"].booleanValue()
        assertFalse(registered())
        db.update("update production_order set pieces=? where id=?", linked, id)
        assertTrue(registered())
        assertTrue(get("$root/orders").single { it["id"].stringValue() == id.toString() }["kits"].booleanValue())
        put(first, input)
        for (edit in listOf(
            mapOf("quantity" to 7),
            mapOf("date" to "2026-11-28"),
            mapOf("partner" to "Diferente"),
            mapOf("unitPrice" to "9"),
            mapOf("stepIndex" to 1),
        )) {
            put(first, input + edit, 409)
        }
        // A1-42, R1-07 e T1-12: nada mais espera no Corte: as 2 kits × 4 rodas que esperavam lá já estão com o terceiro.
        assertEquals(
            "Nenhuma peça espera na etapa Corte desta OS.",
            put("$root/${UUID.randomUUID()}", input, 409)["error"].stringValue(),
        )
        val receive = "$first/returns/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-27", "returned" to 8, "lost" to 0, "note" to "Retorno")
        put(receive, body + ("note" to ""), 400)
        put(receive, body + ("returned" to 0), 400)
        val early = put(receive, body + ("date" to "2026-11-26"), 409)["error"].stringValue()
        assertEquals("A data do retorno não pode ser anterior à data do envio.", early)
        put("$root/${UUID.randomUUID()}/returns/${UUID.randomUUID()}", body, 404)
        put(receive, body)
        put(receive, body + ("note" to "Outro"), 409)
        val lot = get(root)["items"].single()
        assertEquals("80.00", lot["serviceOnReturned"].stringValue())
        // A busca acha o lote pela OS (como a tela mostra) e pela peça, gravadas no envio.
        val number = "OS-" + get("$base/$id")["number"].longValue().toString().padStart(4, '0')
        assertEquals(lot, get("$root?q=$number")["items"].single())
        assertEquals("Roda · Corte", lot["piece"].stringValue())
        assertEquals(lot, get("$root?q=RODA")["items"].single())
        // Terceiro dia, T1-08: sem diferenciar acento.
        assertEquals(lot, get("$root?q=rodá")["items"].single())
    }

    @Test fun migratedPieceLotsRetainTheirOriginalLossAndSettlementMethod() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 2))
        put("$base/$order/release")
        val key = UUID.randomUUID()
        val lot = "/api/units/$plant/outsourcing/$key"
        val input = mapOf(
            "orderId" to order,
            "pieceIndex" to 0,
            "stepIndex" to 0,
            "quantity" to 2,
            "date" to "2026-11-26",
            "partner" to "Oficina",
            "unitPrice" to "2",
        )
        put(lot, input)
        db.rewritingLedger("external_shipment") {
            db.update("update external_shipment set release_on_completion=false where plant_id=? and id=?", plant, key)
        }
        val supply = mapOf("date" to "2026-11-27", "quantity" to 1, "note" to "Reposição")
        put("$lot/supplements/${UUID.randomUUID()}", supply + ("note" to ""), 400)
        put("$lot/supplements/${UUID.randomUUID()}", supply, 409)
        val row = put(
            "$lot/returns/${UUID.randomUUID()}",
            mapOf(
                "date" to "2026-11-27",
                "returned" to 1,
                "lost" to 1,
                "note" to "Parcial com avaria",
            ),
        )
        assertEquals(0, row["pending"].intValue())
        assertEquals("2.00", row["serviceOnReturned"].stringValue())
        assertTrue(row["releasedOn"].isNull)
    }
}
