package erp

import erp.access.domain.DESCRIPTION_MAX
import erp.access.domain.EMAIL_MAX
import erp.access.domain.PASSWORD_MAX
import erp.costs.domain.CHANNEL_NAME_MAX
import erp.engineering.domain.CatalogRules
import erp.engineering.domain.SheetLimits
import erp.harness.RepoFiles
import erp.shared.kernel.Limits
import erp.shared.kernel.Login
import erp.shared.kernel.Search
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * O texto que a pessoa digita tem um limite só: a constante do domínio, a largura da coluna e o `maxLength` do pedido no
 * contrato. Toda coluna de texto e todo texto dos pedidos estão em [typed] ou, com o motivo, em [otherColumns] e
 * [otherInputs]; o que falta e o que sobra reprovam.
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
                "put /production-orders/{id}/closure.reason", "put /sales/products/{product}/opening/correction.reason",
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
        // O nome da conta também chega do provedor de login: a coluna não tem largura.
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

    /** As colunas de texto que ninguém digita, por nome ou por `tabela.coluna`. */
    private val otherColumns = mapOf(
        "identificador ou chave" to setOf(
            "action", "business_group.id", "directory_client", "group_id", "job_role.id", "permission_key", "plant.id", "plant_id",
            "product_channel_price.channel_id", "realm", "role_id", "sales_channel.channel_id", "sector.id", "sector_id",
            "web_host",
        ),
        "quem fez, copiado da sessão" to setOf(
            "access_audit.ip", "actor", "actor_issuer", "actor_name", "actor_subject", "cancelled_by", "cancelled_issuer",
            "closed_by", "closed_issuer", "created_by", "created_issuer", "estimated_by", "estimated_issuer", "issuer", "opening_actor",
            "opening_issuer", "released_by", "released_issuer", "resolved_by", "resolved_issuer", "subject",
        ),
        "valor de lista fechada" to setOf("contract_unit", "excess_to", "inspection_kind", "kind", "media_type", "reverses", "state"),
        "calculado pelo sistema" to setOf("lot_name", "name_key", "plant_scope", "sector_scope"),
        "documento JSON" to setOf(
            "actor_snapshot", "body", "bundle_lines", "materials", "parameters", "pieces", "product_steps", "shifts", "shortage",
            "snapshot", "stock_output", "stock_parts",
        ),
        "trilha de auditoria, que copia o fato" to setOf("access_audit.reason", "result", "target"),
        "cadastro da implantação" to setOf("business_group.name", "finance_url", "job_role.name", "jwks_uri", "plant.name", "time_zone"),
    )

    /** Os textos dos pedidos que não são texto livre, por nome do campo ou pelo caminho inteiro. */
    private val otherInputs = mapOf(
        "identificador, chave ou marca de página" to setOf("after", "releasesAfter", "rights", "sector", "sectorId"),
        "decimal conferido pelo formato" to setOf(
            "amount", "commission", "fixedFee", "margin", "minutes", "put /costs/stage-rates.*", "quantity", "tax", "totalCost",
            "unitPrice",
        ),
        "horário" to setOf("breakStart", "end", "start"),
        "escolhido entre os que existem" to setOf("basis", "get /outsourcing?partner", "method"),
        "foto, com limite em bytes" to setOf("dataUrl"),
    )

    private val contract = json.readTree(RepoFiles.doc("openapi.json"))
    private val schemas = contract["components"]["schemas"]
    private val requests = sortedMapOf<String, Int?>()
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
        val limits = typed.flatMap { text -> text.columns.map { it to text.width } }.toMap().toSortedMap()
        val (known, declared) = columns.toSortedMap().entries.partition { (name, _) ->
            name !in limits && (name in others || name.substringAfter('.') in others)
        }
        assertEquals(
            limits,
            declared.associate { it.toPair() },
            "Coluna de texto: esperado o limite do domínio, veio a largura do banco",
        )
        assertEquals(
            emptySet<String>(),
            others - known.flatMap { listOf(it.key, it.key.substringAfter('.')) }.toSet(),
            "Coluna que não existe mais",
        )
    }

    @Test fun everyTextOfARequestDeclaresTheLimitOfTheDomain() {
        val others = otherInputs.values.flatten().toSet()
        val (known, declared) = requests.entries.partition { (name, _) -> name in others || lastName(name) in others }
        val fields = typed.flatMap { text -> text.fields.map { it to text } }.toMap().toSortedMap()
        assertEquals(
            fields.filterKeys { it !in responses }.mapValues { it.value.max },
            declared.associate { it.toPair() },
            "Texto de pedido: esperado o limite do domínio, veio o maxLength do contrato",
        )
        assertEquals(
            fields.filterKeys { it in responses }.mapValues { it.value.reads },
            responses.filterValues { it != null },
            "Texto de resposta com maxLength no contrato",
        )
        assertEquals(emptySet<String>(), others - known.flatMap { listOf(it.key, lastName(it.key)) }.toSet(), "Campo que não existe mais")
    }

    private fun lastName(name: String) = name.substringAfterLast('?').substringAfterLast('.')

    private companion object {
        /** O `character_maximum_length` do `longtext`. */
        const val UNBOUNDED = 4_294_967_295
    }
}
