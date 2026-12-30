package erp

import erp.access.domain.DESCRIPTION_MAX
import erp.access.domain.EMAIL_MAX
import erp.access.domain.PASSWORD_MAX
import erp.costs.domain.CHANNEL_NAME_MAX
import erp.engineering.domain.CatalogRules
import erp.engineering.domain.SheetLimits
import erp.harness.RepoFiles
import erp.plant.domain.STATIONS_MAX
import erp.production.domain.WORKED_MINUTES_MAX
import erp.productivity.domain.Maintenance
import erp.productivity.domain.Preventive
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.Caps
import erp.shared.kernel.Limits
import erp.shared.kernel.Login
import erp.shared.kernel.MAX_OFFSET_MINUTES
import erp.shared.kernel.Search
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalTime

/**
 * O texto e o número que a pessoa digita têm um limite só. O do texto é a constante do domínio, a largura da coluna e o
 * `maxLength` do pedido no contrato; o do número, a constante do domínio e o `maximum`. Toda coluna de texto e todo texto dos
 * pedidos estão em [typed] ou, com o motivo, em [otherColumns] e [otherInputs]; todo inteiro dos pedidos, em [numbers] ou em
 * [otherNumbers]. O que falta e o que sobra reprovam.
 */
@SpringBootTest
class TextLimitsTest @Autowired constructor(val db: JdbcTemplate, json: ObjectMapper) {
    /** [width] é a largura da coluna, e [reads], o limite da resposta, só quando diferem do [max] que o domínio aceita. */
    private class Typed(
        val max: Int,
        val columns: Set<String>,
        val fields: Set<String>,
        val width: Long = max.toLong(),
        val reads: Int = max,
    )

    private val typed = listOf(
        Typed(
            Limits.NOTE,
            setOf(
                "external_return.note", "external_supplement.note", "internal_order_cost.estimate_source", "kit_correction.reason",
                "kit_correction.resolution", "machine_maintenance.note", "operational_decision.reason", "piece_movement.reason",
                "production_order.closure_reason", "sale_inspection_reversal.reason", "sale_return_event.reason",
            ),
            setOf(
                "MaintenanceInput.note", "PartMoveInput.reason", "Reason.reason", "Recount.reason", "ReturnInput.note",
                "put /costs/internal-orders/{id}/estimate.source", "put /costs/internal-orders/{id}/estimate/correction.reason",
                "put /costs/internal-orders/{id}/estimate/correction.source", "put /outsourcing/{key}/supplements/{event}.note",
                "put /production-orders/{id}/closure.reason",
                "put /sales/{id}/dispatches/{dispatch}/adjustments/{event}.reason",
                "put /sales/{id}/dispatches/{dispatch}/inspections/{event}.reason",
                "put /sales/{id}/dispatches/{dispatch}/inspections/{inspection}/reversals/{event}.reason",
            ),
        ),
        Typed(
            Limits.NAME,
            setOf(
                "access_audit.actor_name",
                "external_shipment.partner",
                "item.name",
                "machine.name",
                "machine_plan.service",
                "material_purchase.supplier",
                "production_order.product_name",
                "stock_account.material_name",
            ),
            setOf("ItemInput.name", "MachineInput.name", "PreventiveInput.service", "PurchaseInput.supplier", "ShipmentInput.partner"),
        ),
        Typed(
            Limits.RECORD_NAME,
            setOf("access_profile.name", "access_team.name", "sector.name"),
            setOf(
                "CreateDirectoryProfile.name",
                "CreateDirectoryTeam.name",
                "DirectoryProfile.name",
                "DirectoryTeam.name",
                "UpdateDirectoryProfile.name",
                "UpdateDirectoryTeam.name",
                "post /user-administration/sectors.name",
            ),
        ),
        // O nome da primeira conta vem da implantação; a coluna é longtext, sem largura.
        Typed(
            Limits.RECORD_NAME,
            setOf("account.name"),
            setOf("CreateDirectoryPerson.name", "DirectoryPerson.name", "PersonEntry.name", "UpdateDirectoryPerson.name"),
            width = UNBOUNDED,
        ),
        // O login da primeira conta vem da implantação, e não da tela: a leitura promete a largura da coluna.
        Typed(
            Login.MAX,
            setOf("account.directory_login"),
            setOf("CreateDirectoryPerson.login", "DirectoryPerson.login", "PersonEntry.login", "UpdateDirectoryPerson.login"),
            width = 128,
            reads = 128,
        ),
        Typed(
            EMAIL_MAX,
            setOf("account.email"),
            setOf("CreateDirectoryPerson.email", "DirectoryPerson.email", "UpdateDirectoryPerson.email"),
        ),
        Typed(PASSWORD_MAX, emptySet(), setOf("CreateDirectoryPerson.temporaryPassword", "UpdateDirectoryPerson.temporaryPassword")),
        Typed(
            DESCRIPTION_MAX,
            setOf("access_profile.description"),
            setOf("CreateDirectoryProfile.description", "DirectoryProfile.description", "UpdateDirectoryProfile.description"),
        ),
        Typed(
            Limits.STEP_NAME,
            setOf("cost_stage_rate.stage", "part_offer.stage", "piece_movement.stage", "piece_movement_total.stage"),
            setOf(
                "IntermediateProductMaterial.step",
                "PartAdjustmentInput.stage",
                "PartInput.step",
                "PartMoveInput.stage",
                "RouteStep.name",
                "SectorParameter.name",
                "StageRate.name",
                "StepParameter.name",
            ),
        ),
        Typed(SheetLimits.INFO, emptySet(), setOf("StepParameter.text")),
        Typed(
            CatalogRules.CODE_MAX,
            setOf("item.code", "item.code_key", "production_order.product_code", "stock_account.material_code", "stock_account.unit_code"),
            setOf("ItemInput.code"),
        ),
        Typed(CatalogRules.DIMENSION_MAX, setOf("item.dimension"), setOf("ItemInput.dimension")),
        Typed(CHANNEL_NAME_MAX, setOf("sales_channel.name"), setOf("ChannelChange.name", "ChannelPricing.name", "SalesChannelOption.name")),
        Typed(
            Limits.SALE_CHANNEL,
            setOf("product_sale.channel", "product_sale.channel_id"),
            setOf("Estimate.channel", "SaleInput.channel", "SaleInput.channelId"),
        ),
        Typed(
            Search.MAX,
            emptySet(),
            setOf(
                "get /outsourcing?q",
                "get /production-orders?q",
                "get /purchases/summary?supplier",
                "get /purchases?supplier",
                "get /sales?q",
                "get /user-administration/people?q",
            ),
        ),
    )

    /** As colunas de texto que ninguém digita. */
    private val otherColumns = mapOf(
        "identificador ou chave" to setOf(
            "access_audit.action", "access_audit.group_id", "access_audit.plant_id", "access_profile.plant_id",
            "access_profile_right.permission_key", "access_profile_right.plant_id", "access_team.plant_id", "access_team.sector_id",
            "access_team_member.plant_id", "access_team_right.permission_key", "account.group_id", "assembly_component.plant_id",
            "assembly_receipt.plant_id", "assembly_separation.plant_id", "assignment.group_id", "assignment.plant_id",
            "assignment.role_id", "assignment.sector_id", "bundle_component.plant_id", "business_group.id", "catalog_lock.group_id",
            "cost_stage_rate.plant_id", "external_closure.plant_id", "external_return.plant_id", "external_settled_total.plant_id",
            "external_shipment.plant_id", "external_supplement.plant_id", "finished_adjustment.plant_id", "finished_kit_loss.plant_id",
            "finished_kit_receipt.plant_id", "finished_stock.plant_id", "internal_consumption.plant_id",
            "internal_order_cost.plant_id", "internal_receipt.plant_id",
            "item.group_id", "item_photo.group_id", "job_role.id", "kit_correction.plant_id", "machine.plant_id", "machine.sector_id",
            "machine_maintenance.plant_id", "machine_maintenance.sector_id", "machine_maintenance_reversal.plant_id",
            "machine_plan.plant_id", "material_price.plant_id", "material_purchase.plant_id", "operational_action.action",
            "operational_decision.action", "operational_decision.plant_id", "operational_grant.action", "operational_grant.group_id",
            "operational_grant.plant_id", "part_offer.group_id", "part_offer.plant_id", "person_rule.permission_key",
            "person_rule.plant_id", "person_rule.sector_id", "piece_account.plant_id", "piece_movement.plant_id",
            "piece_movement_total.plant_id", "plant.group_id", "plant.id", "plant_calendar.plant_id", "plant_lock.plant_id",
            "product_base_price.group_id", "product_base_price.plant_id", "product_channel_price.channel_id",
            "product_channel_price.group_id", "product_channel_price.plant_id", "product_sale.plant_id",
            "production_closure_material.plant_id", "production_order.group_id", "production_order.plant_id",
            "production_report_material.plant_id", "production_report_reversal.plant_id", "production_report_worked_fix.plant_id",
            "production_settled_part.plant_id", "production_stage_report.plant_id", "production_stage_start.plant_id",
            "removed_record.plant_id", "role_action.action", "role_action.role_id", "sale_dispatch.plant_id",
            "sale_inspection_reversal.plant_id", "sale_return_event.plant_id", "sales_channel.channel_id", "sales_channel.plant_id",
            "sector.id", "sector.plant_id", "stock_account.group_id", "stock_account.plant_id", "stock_movement.plant_id",
            "stock_reservation.plant_id", "team_member.group_id", "team_member.plant_id", "team_member.sector_id",
            "team_schedule.plant_id", "team_schedule.sector_id", "tenant.directory_client", "tenant.group_id", "tenant.realm",
            "tenant.web_host", "user_policy.plant_id",
        ),
        "quem fez, copiado da sessão" to setOf(
            "access_audit.actor", "access_audit.ip", "access_audit.issuer", "account.issuer", "account.subject",
            "assembly_separation.actor_issuer", "assembly_separation.actor_subject", "assembly_separation.cancelled_by",
            "assembly_separation.cancelled_issuer", "external_closure.actor_issuer", "external_closure.actor_subject",
            "external_return.actor_issuer", "external_return.actor_subject", "external_shipment.actor_issuer",
            "external_shipment.actor_subject", "external_supplement.actor_issuer", "external_supplement.actor_subject",
            "finished_adjustment.actor_issuer", "finished_adjustment.actor_subject",
            "finished_kit_loss.actor_issuer", "finished_kit_loss.actor_name", "finished_kit_loss.actor_subject",
            "finished_kit_receipt.actor_issuer", "finished_kit_receipt.actor_name", "finished_kit_receipt.actor_subject",
            "finished_stock.opening_actor", "finished_stock.opening_issuer", "internal_order_cost.estimated_by",
            "internal_order_cost.estimated_issuer", "internal_receipt.actor_issuer", "internal_receipt.actor_name",
            "internal_receipt.actor_subject", "kit_correction.actor_issuer", "kit_correction.actor_subject", "kit_correction.resolved_by",
            "kit_correction.resolved_issuer", "machine_maintenance.actor_issuer", "machine_maintenance.actor_subject",
            "machine_maintenance_reversal.actor_issuer", "machine_maintenance_reversal.actor_subject", "material_price.actor_issuer",
            "material_price.actor_subject", "material_purchase.actor_issuer", "material_purchase.actor_subject",
            "piece_movement.actor_issuer", "piece_movement.actor_subject", "product_sale.actor_issuer", "product_sale.actor_subject",
            "product_sale.cancelled_by", "product_sale.cancelled_issuer", "production_order.closed_by", "production_order.closed_issuer",
            "production_order.created_by", "production_order.created_issuer", "production_order.released_by",
            "production_order.released_issuer", "production_report_reversal.actor_issuer", "production_report_reversal.actor_name",
            "production_report_reversal.actor_subject", "production_report_worked_fix.actor_issuer",
            "production_report_worked_fix.actor_name", "production_report_worked_fix.actor_subject",
            "production_stage_report.actor_issuer", "production_stage_report.actor_name", "production_stage_report.actor_subject",
            "production_stage_start.actor_issuer", "production_stage_start.actor_name", "production_stage_start.actor_subject",
            "publication.actor", "publication.actor_issuer", "removed_publication.actor_issuer", "removed_publication.actor_subject",
            "sale_dispatch.actor_issuer", "sale_dispatch.actor_subject", "sale_inspection_reversal.actor_issuer",
            "sale_inspection_reversal.actor_subject", "sale_return_event.actor_issuer", "sale_return_event.actor_subject",
            "stock_movement.actor_issuer", "stock_movement.actor_subject", "tenant.issuer",
        ),
        "valor de lista fechada" to setOf(
            "external_settled_total.contract_unit", "external_shipment.contract_unit", "item.kind", "item_photo.media_type",
            "kit_correction.state", "piece_movement.kind", "piece_movement_total.kind", "piece_movement_total.reverses",
            "production_stage_report.excess_to", "sale_inspection_reversal.inspection_kind", "sale_return_event.kind",
            "stock_movement.kind",
        ),
        "calculado pelo sistema" to setOf(
            "assignment.plant_scope",
            "assignment.sector_scope",
            "external_shipment.lot_name",
            "person_rule.sector_scope",
            "sales_channel.name_key",
        ),
        "documento JSON" to setOf(
            "draft.body", "production_order.bundle_lines", "production_order.materials", "production_order.pieces",
            "production_order.product_steps", "production_order.shortage", "production_order.stock_output",
            "production_order.stock_parts", "publication.actor_snapshot", "publication.body", "removed_record.snapshot",
            "sector.parameters", "team_schedule.shifts",
        ),
        "trilha de auditoria, que copia o fato" to setOf("access_audit.reason", "access_audit.result", "access_audit.target"),
        "cadastro da implantação" to setOf(
            "business_group.name",
            "job_role.name",
            "plant.name",
            "plant_calendar.time_zone",
            "tenant.finance_url",
            "tenant.jwks_uri",
        ),
    )

    /** Os textos dos pedidos que não são texto livre. */
    private val otherInputs = mapOf(
        "identificador, chave ou marca de página" to setOf(
            "CreateDirectoryProfile.rights", "CreateDirectoryTeam.rights", "CreateDirectoryTeam.sectorId", "DirectoryRule.sectorId",
            "MachineInput.sectorId", "RouteStep.sectorId", "UpdateDirectoryProfile.rights", "UpdateDirectoryTeam.rights",
            "UpdateDirectoryTeam.sectorId", "get /outsourcing?after", "get /production-orders/corrections?after",
            "get /production-orders?after", "get /productivity/maintenance?after", "get /productivity/people/{person}/reports?after",
            "get /productivity/people/{person}/reports?sector", "get /purchases?after", "get /sales?after",
            "get /stock/materials/{materialId}?after", "get /stock/materials/{materialId}?releasesAfter",
            "get /stock/parts/{partId}?after", "get /stock/products/{productId}?after", "get /user-administration/people?after",
        ),
        "decimal conferido pelo formato" to setOf(
            "Estimate.commission", "Estimate.fixedFee", "Estimate.margin", "Estimate.tax", "PurchaseInput.amount",
            "PurchaseInput.quantity", "SaleInput.unitPrice", "ShipmentInput.unitPrice", "StageRate.minutes", "put /costs/stage-rates.*",
            "put /production-orders/{id}/closure.totalCost",
        ),
        "horário" to setOf("TeamShift.breakStart", "TeamShift.end", "TeamShift.start"),
        "escolhido entre os que existem" to setOf("Estimate.method", "get /outsourcing?partner", "get /planning/replenishment?basis"),
        "foto, com limite em bytes" to setOf("ItemPhoto.dataUrl"),
    )

    /** O teto de cada inteiro dos pedidos: a constante do domínio e os campos do contrato. */
    private val numbers = listOf<Pair<Number, Set<String>>>(
        Caps.KITS to setOf(
            "CreateOrder.quantity",
            "OpeningInput.quantity",
            "SaleInput.quantity",
            "get /production-orders/materials?quantity",
            "put /sales/{id}/dispatches/{dispatch}/adjustments/{event}.quantity",
            "put /sales/{id}/dispatches/{dispatch}/inspections/{event}.damaged",
            "put /sales/{id}/dispatches/{dispatch}/inspections/{event}.good",
            "put /sales/{id}/dispatches/{event}.quantity",
        ),
        Caps.UNITS to setOf(
            "PartAdjustmentInput.current", "PartAdjustmentInput.target", "PartMoveInput.quantity",
            "ProductAdjustmentInput.current", "ProductAdjustmentInput.target", "Recount.counted",
            "ReportStageInput.excess", "ReportStageInput.excessLost",
            "ReportStageInput.lost", "ReportStageInput.quantity", "ReturnInput.lost", "ReturnInput.returned",
            "ShipmentInput.quantity", "put /outsourcing/{key}/supplements/{event}.quantity",
            "put /planning/orders/{id}/separations/{key}.quantity",
            "put /production-orders/{id}/finished-receipts/{requestId}.lost",
            "put /production-orders/{id}/finished-receipts/{requestId}.quantity",
        ),
        SheetLimits.PIECES_PER_KIT to setOf("BundleLine.quantity", "PieceLine.quantity"),
        SheetLimits.PER_CYCLE to setOf(
            "IntermediateProductMaterial.unitsYielded",
            "PartInput.piecesPerUnit",
            "PartInput.unitsPerCycle",
            "StepParameter.every",
        ),
        WORKED_MINUTES_MAX to setOf("ReportStageInput.minutes", "WorkedCorrectionInput.minutes"),
        STATIONS_MAX to setOf("TeamSchedule.stations"),
        DAYS_PER_WEEK to setOf("TeamShift.days"),
        // O intervalo cabe no turno, e o turno, no dia.
        LocalTime.MAX.toSecondOfDay() / SECONDS_PER_MINUTE to setOf("TeamShift.breakMinutes"),
        Preventive.MAX_DAYS to setOf("PreventiveInput.everyDays"),
        Maintenance.DAY_MINUTES to setOf("MaintenanceInput.stoppedMinutes"),
        MAX_OFFSET_MINUTES to setOf("get /dashboard?offset", "get /planning/replenishment?offset"),
        BasisPoints.WHOLE to setOf("ChannelChange.rates.commission", "ChannelChange.rates.payment", "ChannelChange.rates.tax"),
        Caps.UNIT_PRICE_CENTS to setOf(
            "BasePrice.price",
            "ChannelChange.rates.fixed",
            "ProductChannelChange.fixedOverride",
            "ProductChannelChange.ref",
            "get /costs/products/{productId}/channels/{channelId}/outcome?direct",
            "get /costs/products/{productId}/channels/{channelId}/outcome?price",
        ),
    ).flatMap { (max, fields) -> fields.map { it to max.toLong() } }.toMap().toSortedMap()

    /** Os inteiros dos pedidos sem teto de domínio: a posição na lista, a versão, a revisão e a consulta do previsto. */
    private val otherNumbers = Regex("""[.?](pieceIndex|stepIndex|version|revision|before)|.*/planned-materials\?.*""")

    private val contract = json.readTree(RepoFiles.doc("openapi.json"))
    private val schemas = contract["components"]["schemas"]
    private val requests = sortedMapOf<String, Int?>()
    private val requestNumbers = sortedMapOf<String, Long?>()
    private val responses = sortedMapOf<String, Int?>()

    init {
        val seen = mutableSetOf<String>()
        for ((path, operations) in contract["paths"].properties()) {
            for ((method, operation) in operations.properties()) {
                val route = "$method ${path.removePrefix("/api/units/{plant}")}"
                operation["parameters"].orEmpty().filter { it["in"].stringValue() == "query" }
                    .forEach { texts("$route?${it["name"].stringValue()}", it["schema"], requests, seen) }
                operation["requestBody"]?.get("content").orEmpty().forEach { texts(route, it["schema"], requests, seen) }
            }
        }
        for ((name, schema) in schemas.properties()) if (seen.add(name)) texts(name, schema, responses, seen)
    }

    private fun JsonNode?.orEmpty(): Iterable<JsonNode> = this ?: emptyList()

    /** Os textos de [schema] sem forma própria (lista, formato ou padrão) e os que têm `maxLength`; cada referência, uma vez. */
    private fun texts(at: String, schema: JsonNode, found: MutableMap<String, Int?>, seen: MutableSet<String>) {
        schema["\$ref"]?.stringValue()?.substringAfterLast('/')?.let { if (seen.add(it)) texts(it, schemas[it], found, seen) }
        for (union in listOf("allOf", "anyOf", "oneOf")) schema[union].orEmpty().forEach { texts(at, it, found, seen) }
        schema["properties"]?.properties()?.forEach { (field, value) -> texts("$at.$field", value, found, seen) }
        schema["items"]?.let { texts(at, it, found, seen) }
        schema["additionalProperties"]?.takeIf { it.isObject }?.let { texts("$at.*", it, found, seen) }
        if (found === requests && schema["type"]?.stringValue() == "integer") requestNumbers[at] = schema["maximum"]?.longValue()
        val max = schema["maxLength"]?.intValue()
        val free = schema["type"]?.stringValue() == "string" && listOf("enum", "format", "pattern").none(schema::has)
        if (free || max != null) found[at] = max
    }

    @Test fun everyTypedColumnHasTheWidthTheDomainAccepts() {
        val columns = db.query(
            """select concat(c.table_name,'.',c.column_name),c.character_maximum_length from information_schema.columns c
            join information_schema.tables t on t.table_schema=c.table_schema and t.table_name=c.table_name
            where c.table_schema=database() and t.table_type='BASE TABLE' and c.table_name not like 'flyway%'
            and c.data_type in ('char','varchar','tinytext','text','mediumtext','longtext')""",
        ) { row, _ -> row.getString(1) to row.getLong(2) }.toMap()
        val others = otherColumns.values.flatten().toSet()
        assertEquals(
            typed.flatMap { text -> text.columns.map { it to text.width } }.toMap().toSortedMap(),
            columns.filterKeys { it !in others }.toSortedMap(),
            "Coluna de texto: esperado o limite do domínio, veio a largura do banco",
        )
        assertEquals(emptySet<String>(), others - columns.keys, "Coluna que não existe mais")
    }

    @Test fun everyTextOfARequestDeclaresTheLimitOfTheDomain() {
        val others = otherInputs.values.flatten().toSet()
        val fields = typed.flatMap { text -> text.fields.map { it to text } }.toMap().toSortedMap()
        assertEquals(
            fields.filterKeys { it !in responses }.mapValues { it.value.max },
            requests.filter { (name, max) -> name !in others || max != null },
            "Texto de pedido: esperado o limite do domínio, veio o maxLength do contrato",
        )
        assertEquals(
            fields.filterKeys { it in responses }.mapValues { it.value.reads },
            responses.filterValues { it != null },
            "Texto de resposta com maxLength no contrato",
        )
        assertEquals(emptySet<String>(), others - requests.keys, "Campo que não existe mais")
    }

    @Test fun everyIntegerOfARequestDeclaresTheLimitOfTheDomain() = assertEquals(
        numbers,
        requestNumbers.filterKeys { !otherNumbers.containsMatchIn(it) },
        "Inteiro de pedido: esperado o limite do domínio, veio o maximum do contrato",
    )

    @Test fun theSectorListsAsManyParametersAsTheDomainAccepts() {
        val sector = contract["paths"]["/api/units/{plant}/user-administration/sectors/{id}"]["put"]["requestBody"]["content"]
        val parameters = sector["application/json"]["schema"]["properties"]["parameters"]
        assertEquals(Limits.STEP_PARAMETERS, parameters["maxItems"].intValue())
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60
        const val DAYS_PER_WEEK = 7

        /** O `character_maximum_length` do `longtext`. */
        const val UNBOUNDED = 4_294_967_295
    }
}
