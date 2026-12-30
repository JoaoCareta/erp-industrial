package erp

import erp.harness.RepoFiles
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
    @Test fun everyTableHasExactlyOneOwner() {
        assertEquals(emptyList<String>(), everyTableHasExactlyOneOwner(SQL))
    }

    @Test fun everyTableDeclaresItsGrowth() {
        assertEquals(emptyList<String>(), everyTableDeclaresItsGrowth(SQL))
    }

    @Test fun onlyTheOwnerQueriesItsTables() {
        assertEquals(emptyList<String>(), onlyTheOwnerQueriesItsTables(RepoFiles.kotlinMain()))
    }

    @Test fun eachModuleCreatesOnlyItsOwnTables() {
        assertEquals(emptyList<String>(), eachModuleCreatesOnlyItsOwnTables(MODULES.flatMap { it.listFiles().orEmpty().toList() }))
    }

    @Test fun viewsReadOtherContextsOnlyThroughPublishedViews() {
        assertEquals(emptyList<String>(), viewsReadOtherContextsOnlyThroughPublishedViews(MODULES.flatMap(::migrations)))
    }

    @Test fun keysAndTriggersCrossOnlyWhereDeclared() {
        val adr = RepoFiles.root.resolve("docs/adr/0006-visoes-publicadas.md")
        assertEquals(emptyList<String>(), keysAndTriggersCrossOnlyWhereDeclared(migrations(RepoFiles.resource("db/erp")), adr))
    }

    @Test fun nobodyLocksThePlantRow() {
        assertEquals(emptyList<String>(), nobodyLocksThePlantRow(RepoFiles.kotlinMain() + SQL.filterNot { it.name == REPLACED_TRIGGERS }))
    }

    companion object {
        /** A baseline não se edita (ADR 0011, M4); a V4 troca os dois gatilhos dela que travavam `plant`. */
        private const val REPLACED_TRIGGERS = "V3__erp_baseline_triggers.sql"

        private val owners = mapOf(
            "access" to setOf(
                "access_audit", "account", "assignment", "business_group", "effective_action", "effective_role", "job_role",
                "operational_action", "operational_decision", "operational_grant", "plant", "plant_calendar", "role_action",
                "team_member", "user_policy", "person_rule", "access_team", "access_team_member", "access_team_right",
                "access_profile", "access_profile_right", "account_display", "removed_record", "tenant", "plant_lock",
            ),
            "plant" to setOf("sector", "team_schedule"),
            "costs" to setOf("internal_order_cost", "sales_channel", "product_channel_price", "cost_stage_rate", "product_base_price"),
            "dashboard" to setOf("management_posting", "shift_event"),
            "engineering" to
                setOf(
                    "catalog_lock",
                    "draft",
                    "item",
                    "item_label",
                    "item_photo",
                    "publication",
                    "removed_publication",
                    "current_publication",
                ),
            "outsourcing" to setOf(
                "external_closure",
                "external_lot_balance",
                "external_shipment_author",
                "external_return",
                "external_settled_total",
                "external_shipment",
                "external_supplement",
                "outsourcing_management_posting",
            ),
            "production" to setOf(
                "finished_kit_loss",
                "finished_kit_receipt",
                "finished_kit_receipt_author",
                "kit_correction",
                "kit_correction_author",
                "order_label",
                "production_closure_material",
                "production_order",
                "production_report_material",
                "production_report_reversal",
                "production_report_worked_fix",
                "production_settled_part",
                "production_shift_event",
                "production_stage_name",
                "production_stage_report",
                "production_stage_start",
                "stage_report_author",
            ),
            "productivity" to
                setOf("machine", "machine_plan", "machine_maintenance", "machine_maintenance_author", "machine_maintenance_reversal"),
            "purchasing" to setOf(
                "material_purchase",
                "material_purchase_author",
                "material_price",
                "purchase_reversal",
                "purchasing_shift_event",
            ),
            "sales" to setOf(
                "product_sale",
                "product_sale_author",
                "sale_dispatch",
                "sale_return_event",
                "sale_inspection_reversal",
                "sales_management_posting",
                "sales_shift_event",
            ),
            "stock" to setOf(
                "assembly_component", "assembly_receipt", "assembly_separation", "assembly_separation_balance", "bundle_component",
                "finished_adjustment", "finished_adjustment_author", "finished_stock", "internal_consumption",
                "internal_receipt", "internal_receipt_author", "part_offer", "piece_account",
                "piece_movement", "piece_movement_author", "piece_movement_total", "stock_account",
                "stock_movement", "stock_movement_author", "stock_reservation", "stock_reversal",
            ),
        )

        /**
         * Visões publicadas: a linguagem que um contexto oferece ao banco dos outros, como a `api` faz no código.
         * Uma visão de outro contexto pode ler estas, e nunca as tabelas do dono.
         */
        private val published = setOf(
            "account_display", "item_label", "order_label", "stock_reversal", "production_shift_event", "sales_shift_event",
            "purchasing_shift_event", "sales_management_posting", "outsourcing_management_posting",
        )

        /** Os contextos com tabela em `db/platform`: a Fábrica saiu do Acesso sem mudar as migrações (ADR 0049). */
        private val platform = listOf("access", "plant").flatMap(owners::getValue)

        private val SQL = RepoFiles.resources("db").flatMap { db -> db.walk().filter { it.extension == "sql" } }
        private val MODULES = listOf("db/platform", "db/erp").map(RepoFiles::resource)
        private val schema by lazy { schema(SQL) }
        private val ownerOf = owners.flatMap { (context, tables) -> tables.map { it to context } }.toMap()

        /** As migrações de um módulo, na ordem em que rodam. */
        private fun migrations(module: File) = module.listFiles().orEmpty().filter { it.name.startsWith("V") }
            .sortedBy { it.name.substringAfter('V').substringBefore("__").toInt() }

        private fun schema(files: List<File>) = files.flatMap {
            Regex("""create\s+(?:or\s+replace\s+)?(?:table|view)\s+(?:if\s+not\s+exists\s+)?`?(\w+)`?""", RegexOption.IGNORE_CASE)
                .findAll(it.readText()).map { match -> match.groupValues[1].lowercase() }
        }.toSet()

        fun everyTableHasExactlyOneOwner(files: List<File>): List<String> {
            val owned = owners.values.flatten()
            val tables = schema(files)
            return owned.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.map { "$it tem mais de um dono" } +
                (tables - owned.toSet()).map { "$it sem dono" } + (owned.toSet() - tables).map { "$it tem dono e não existe" }
        }

        /**
         * ADR 0042: a trava da fábrica é a linha de `plant_lock`. A de `plant` é a linha-mãe de quase tudo, e quem a trava
         * disputa com toda gravação da fábrica; mudar a linha (`update`) também a trava. A consulta entre
         * parênteses não trava, então fica de fora.
         */
        fun nobodyLocksThePlantRow(files: List<File>): List<String> {
            val rest = """[^;()"]*(?:\([^()]*\)[^;()"]*)*"""
            val read = """(?:from|join)\s+`?plant`?\s$rest\b(?:for\s+update|lock\s+in\s+share\s+mode)"""
            val write = """update\s+`?plant`?\s$rest\bset"""
            val lock = Regex("""(?i)\b(?:$read|$write)\b""")
            return files.flatMap { file ->
                lock.findAll(file.readText()).map { "${file.name}: ${it.value.replace(Regex("\\s+"), " ")}" }
            }
        }

        fun onlyTheOwnerQueriesItsTables(files: List<File>): List<String> = files.map { it to RepoFiles.packageOf(it) }
            .filter { (_, pkg) -> ".adapters" in pkg }
            .flatMap { (file, pkg) ->
                val context = pkg.split('.')[1]
                val sql = Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:[^\"\\\\]|\\\\.)*\"").findAll(file.readText()).joinToString(" ") { it.value }
                schema.filter { table ->
                    Regex("""(?i)\b(from|join|into|update|exists)\s+$table\b""").containsMatchIn(sql) &&
                        table !in owners[context].orEmpty()
                }
                    .map { "${file.name} cita $it" }
            }

        /**
         * ADR 0011 (M1): cada módulo cria só as tabelas do seu dono — o Acesso e a Fábrica em `db/platform`, o resto em `db/erp` —
         * e a plataforma nunca aponta FK para uma tabela do ERP. O módulo de cada arquivo é a pasta onde ele está.
         */
        fun eachModuleCreatesOnlyItsOwnTables(files: List<File>): List<String> {
            val created = Regex("""create\s+(?:or\s+replace\s+)?(?:table|view)\s+`?(\w+)`?""", RegexOption.IGNORE_CASE)
            val violations = files.filter { it.extension == "sql" }.flatMap { file ->
                created.findAll(file.readText()).map { it.groupValues[1].lowercase() }
                    .filter { (it in platform) != (file.parentFile.name == "platform") }
                    .map { "${file.name} cria $it" }
            }
            val platformReferences = files.filter { it.parentFile.name == "platform" }.flatMap { file ->
                Regex("""(?i)references\s+`?(\w+)`?""").findAll(file.readText()).map { it.groupValues[1].lowercase() }
                    .filter { it !in platform }.map { "${file.name} aponta FK para $it" }
            }
            return violations + platformReferences
        }

        /**
         * Vale a definição mais recente de cada visão: migrações posteriores a substituem com `create or replace`. Os arquivos
         * chegam na ordem em que rodam.
         */
        fun viewsReadOtherContextsOnlyThroughPublishedViews(migrations: List<File>): List<String> {
            val definition = Regex("""create\s+(?:or\s+replace\s+)?view\s+(\w+)\s+as([\s\S]*?);""", RegexOption.IGNORE_CASE)
            val views = migrations
                .flatMap { file -> definition.findAll(file.readText()).map { it.groupValues[1].lowercase() to it.groupValues[2] } }
                .toMap()
            return views.flatMap { (view, body) ->
                Regex("""(?i)\b(?:from|join)\s+(\w+)""").findAll(body).map { it.groupValues[1].lowercase() }
                    .filter { it in schema && ownerOf[it] != ownerOf[view] && it !in published }
                    .map { "$view lê $it" }.toSet()
            }
        }

        /**
         * A chave estrangeira e o gatilho de `db/erp` que alcançam a tabela de outro contexto estão na tabela do ADR 0006 [adr], com
         * o motivo, e o que ela declara existe: a chave pela tabela de onde sai, o gatilho pelo nome. As [migrations] chegam na ordem
         * em que rodam: a chave que uma posterior tira e o gatilho que ela troca não contam.
         */
        fun keysAndTriggersCrossOnlyWhereDeclared(migrations: List<File>, adr: File): List<String> {
            val sql = migrations.map { file -> file.readText().replace("`", "").replace(Regex("--[^\n]*"), "").lowercase() }
            val crossings = (crossingKeys(sql) + crossingTriggers(sql)).toSet()
            val declared = declaredCrossing.findAll(adr.readText()).flatMap { row ->
                val (table, sources) = row.destructured
                Regex("""`(\w+)`""").findAll(sources).map { it.groupValues[1] to table }
            }.toSet()
            return (crossings - declared).map { (source, table) -> "$source alcança $table sem estar no ADR 0006" } +
                (declared - crossings).map { (source, table) -> "$source não alcança $table, que o ADR 0006 declara" }
        }

        private val declaredCrossing = Regex("""(?m)^\| `(\w+)` \| (`[^|]*) \| [^|]+ \|$""")
        private val tableChange = Regex("""\b(?:create|alter) table (?:if not exists )?(\w+)([^;]*);""")
        private val droppedKey = Regex("""drop foreign key (\w+)""")
        private val foreignKey = Regex("""(?:constraint\s+(\w+)\s+foreign\s+key\s*\([^)]*\)\s*)?\breferences\s+(\w+)""")
        private val trigger = Regex("""create (?:or replace )?trigger (\w+) (?:before|after) \w+ on (\w+)((?:(?!\$\$|create )[\s\S])*)""")

        /** A tabela de cada chave e a alheia que ela aponta; a chave sem nome conta pelas duas. */
        private fun crossingKeys(sql: List<String>): List<Pair<String, String>> {
            val keys = mutableMapOf<String, Pair<String, String>>()
            sql.flatMap { tableChange.findAll(it) }.forEach { change ->
                val (table, body) = change.destructured
                droppedKey.findAll(body).forEach { keys.remove(it.groupValues[1]) }
                foreignKey.findAll(body).forEach {
                    val (name, target) = it.destructured
                    keys[name.ifEmpty { "$table $target" }] = table to target
                }
            }
            return keys.values.filter { (table, target) -> ownerOf[table] != ownerOf[target] }
        }

        /** O nome de cada gatilho e cada tabela alheia, fora as visões publicadas, que o corpo dele lê ou grava. */
        private fun crossingTriggers(sql: List<String>): List<Pair<String, String>> =
            sql.flatMap { trigger.findAll(it) }.associate { it.groupValues[1] to (it.groupValues[2] to it.groupValues[3]) }
                .flatMap { (name, definition) ->
                    val (table, body) = definition
                    Regex("""\b(?:from|join|into|update)\s+(\w+)""").findAll(body).map { it.groupValues[1] }
                        .filter { it in schema && ownerOf[it] != ownerOf[table] && it !in published }.map { name to it }
                }

        /**
         * Tabelas (e visões) que crescem com o uso: movimentos, eventos, OS, vendas, compras e auditoria. O `EXPLAIN` de
         * cada `select` da integração (QueryChecks) reprova a leitura de uma delas inteira. As demais são cadastros, `BOUNDED`.
         */
        val grows = setOf(
            "access_audit", "operational_decision", "removed_record", "internal_order_cost", "management_posting", "shift_event",
            "draft", "publication", "removed_publication", "current_publication", "external_closure", "external_lot_balance",
            "external_return", "external_shipment", "external_supplement",
            "outsourcing_management_posting", "piece_movement", "piece_movement_author", "finished_kit_receipt",
            "finished_kit_receipt_author", "finished_kit_loss", "kit_correction",
            "kit_correction_author", "order_label", "production_order", "production_shift_event", "production_stage_name",
            "production_stage_report", "stage_report_author", "production_report_material", "production_report_reversal",
            "production_report_worked_fix", "production_closure_material",
            "material_purchase", "purchase_reversal", "purchasing_shift_event", "product_sale", "sale_dispatch", "sale_return_event",
            "sale_inspection_reversal",
            "sales_management_posting", "sales_shift_event", "assembly_component", "assembly_receipt", "assembly_separation",
            "assembly_separation_balance", "internal_consumption", "internal_receipt", "internal_receipt_author", "stock_movement",
            "stock_reservation", "stock_reversal", "machine_maintenance", "machine_maintenance_reversal", "bundle_component",
            "material_purchase_author", "product_sale_author", "external_shipment_author", "machine_maintenance_author",
            "stock_movement_author", "finished_adjustment", "finished_adjustment_author",
        )
        val bounded = setOf(
            "account", "assignment", "business_group", "effective_action", "effective_role", "job_role", "operational_action",
            "operational_grant", "plant", "plant_calendar", "role_action", "sector", "team_member", "user_policy", "person_rule",
            "access_team", "access_team_member", "access_team_right", "access_profile", "access_profile_right", "account_display",
            "tenant", "sales_channel", "product_channel_price", "cost_stage_rate", "product_base_price", "catalog_lock", "item",
            "item_label", "item_photo", "finished_stock", "piece_account", "stock_account", "material_price", "team_schedule",
            "machine", "machine_plan", "production_stage_start", "production_settled_part", "piece_movement_total",
            "plant_lock", "part_offer", "external_settled_total",
        )

        /** Toda tabela diz se cresce com o uso ou se é cadastro; tabela nova sem marcação reprova. */
        fun everyTableDeclaresItsGrowth(files: List<File>): List<String> {
            val tables = schema(files)
            return (tables - grows - bounded).map { "$it sem GROWS nem BOUNDED" } +
                (grows intersect bounded).map { "$it em GROWS e BOUNDED" } +
                (grows + bounded - tables).map { "$it marcada e não existe" }
        }
    }
}
