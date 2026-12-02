package erp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Cada tabela (ou visão de leitura) pertence a um contexto, e só o adaptador de persistência desse contexto a cita em SQL.
 * Os demais contextos chegam aos dados pela `api` do dono.
 */
@Tag("architecture")
class TableOwnershipTest {
    private val owners = mapOf(
        "access" to setOf(
            "access_audit", "account", "assignment", "business_group", "effective_action", "effective_role", "job_role",
            "operational_action", "operational_decision", "operational_grant", "plant", "plant_calendar", "role_action", "sector",
            "team_member", "user_policy", "person_rule", "access_team", "access_team_member", "access_team_right",
            "access_profile", "access_profile_right",
        ),
        "costs" to setOf("internal_order_cost", "sales_channel", "product_channel_price"),
        "dashboard" to setOf("management_posting", "shift_event"),
        "engineering" to setOf("draft", "item", "item_photo", "publication"),
        "outsourcing" to setOf("external_lot_balance", "external_return", "external_shipment", "external_supplement"),
        "planning" to setOf("piece_movement"),
        "production" to setOf(
            "finished_kit_receipt",
            "kit_correction",
            "kit_correction_author",
            "production_order",
            "production_stage_report",
            "stage_report_author",
        ),
        "purchasing" to setOf("material_purchase"),
        "sales" to setOf("product_sale", "sale_dispatch", "sale_return_event"),
        "stock" to setOf(
            "assembly_component", "assembly_receipt", "assembly_separation", "assembly_separation_balance", "finished_stock",
            "internal_consumption", "internal_receipt", "internal_receipt_author", "piece_account", "stock_account", "stock_movement",
            "stock_reservation",
        ),
    )

    private val schema = File("src/main/resources/db").walk().filter { it.extension == "sql" }
        .flatMap {
            Regex("""create\s+(?:or\s+replace\s+)?(?:table|view)\s+(?:if\s+not\s+exists\s+)?(\w+)""", RegexOption.IGNORE_CASE)
                .findAll(it.readText()).map { match -> match.groupValues[1].lowercase() }
        }
        .toSet()

    @Test fun everyTableHasExactlyOneOwner() {
        val owned = owners.values.flatten()
        assertEquals(owned.size, owned.toSet().size, "Tabela com mais de um dono")
        assertEquals(schema, owned.toSet())
    }

    @Test fun onlyTheOwnerQueriesItsTables() {
        val violations = File("src/main/kotlin/erp").walk().filter {
            it.isFile && it.extension == "kt" && "adapters" in it.path
        }.flatMap { file ->
            val context = file.relativeTo(File("src/main/kotlin/erp")).path.replace('\\', '/').substringBefore('/')
            val sql = Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:[^\"\\\\]|\\\\.)*\"").findAll(file.readText()).joinToString(" ") { it.value }
            schema.filter { table ->
                Regex("""(?i)\b(from|join|into|update|exists)\s+$table\b""").containsMatchIn(sql) &&
                    table !in owners[context].orEmpty()
            }
                .map { "${file.name} cita $it" }
        }.toList()
        assertEquals(emptyList<String>(), violations)
    }
}
