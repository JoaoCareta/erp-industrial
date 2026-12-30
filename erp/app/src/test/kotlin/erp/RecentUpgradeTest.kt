package erp

import erp.access.domain.PermissionCatalog
import erp.production.application.ExecutionService
import erp.shared.adapters.persistence.Migrations
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.application.MaterialLedgerService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.io.File
import java.util.UUID

/**
 * Ensaio de upgrade.ps1: `install` cria o banco com as migrações da versão em produção e anota quantos registros há
 * em cada tabela; `check` sobe a versão atual sobre o mesmo banco (ou, no corte do ADR 0011, sobre o banco novo para
 * onde os dados foram copiados) e confere esquema, registros e leituras. Os históricos do Flyway ficam fora da contagem.
 * O `install` também grava um razão de material, só com colunas que as duas versões têm, para o `check` conferir o físico que a
 * migração preencheu (ADR 0046): a demonstração não traz nenhum.
 * Nas tabelas de direitos só contam as chaves do catálogo: a chave que sai dele sai também do banco, numa correção de
 * dados própria (ADR 0011, M6), e as demais linhas não podem mudar.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "install|check")
class RecentUpgradeTest @Autowired constructor(
    val db: JdbcTemplate,
    val migrations: Migrations,
    val execution: ExecutionService,
    val ledger: MaterialLedgerService,
) {
    private val file = File(System.getenv("ERP_RECENT_COUNTS"))

    private fun counts(): Map<String, Long> = db.queryForList(
        "select table_name from information_schema.tables where table_schema = database() and table_type = 'BASE TABLE' " +
            "and table_name not like 'flyway\\_%'",
        String::class.java,
    ).filterNotNull().associateWith { table ->
        if (table in RIGHTS) {
            db.queryForList("select permission_key from `$table`", String::class.java)
                .count { it in PermissionCatalog.keys }.toLong()
        } else {
            db.one("select count(*) from `$table`", Long::class.java)
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "install")
    fun recordsTheRecentInstallation() {
        recordALedger()
        val counts = counts()
        assertTrue(counts.values.sum() > 0, "A instalação recente precisa de registros para o ensaio")
        file.writeText(counts.entries.joinToString("\n") { (table, rows) -> "$table=$rows" })
    }

    /** Uma conta com os seis tipos de lançamento e uma reserva em parte baixada; a outra, sem lançamento nenhum. */
    private fun recordALedger() {
        val plant = db.queryForMap("select id,group_id from plant order by id limit 1")
        val unit = UUID.randomUUID()
        val item = "insert into item(id,group_id,kind,code,name,dimension,active,unit_id) values(?,?,?,?,?,'contagem',true,?)"
        db.update(item, unit, plant["group_id"], "unit", "ENSAIO", "Unidade do ensaio", null)
        val (moved, unmoved) = List(2) { UUID.randomUUID() }
        for ((material, code) in listOf(moved to "ENSAIO-1", unmoved to "ENSAIO-2")) {
            db.update(item, material, plant["group_id"], "material", code, code, unit)
            db.update(
                "insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code) values(?,?,?,?,?,'ENSAIO')",
                plant["id"],
                material,
                code,
                code,
                unit,
            )
        }
        val (receipt, use, order) = List(3) { UUID.randomUUID() }
        fun move(kind: String, quantity: String, key: UUID = UUID.randomUUID(), source: UUID? = null, of: UUID? = null) = db.update(
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,source_id,order_id,report_id,actor_issuer,
            actor_subject) values(?,?,?,?,?,?,?,?,'ensaio','upgrade')""",
            plant["id"],
            moved,
            key,
            kind,
            quantity.toBigDecimal(),
            source,
            of,
            of,
        )
        move("opening", "100.000001")
        move("receipt", "7", receipt)
        move("reversal", "-7", source = receipt)
        move("internal", "0.5")
        move("consumption", "-30.25", use, of = order)
        move("return", "30.25", source = use, of = order)
        move("consumption", "-40", of = UUID.randomUUID())
        db.update(
            "insert into stock_reservation(plant_id,material_id,order_id,quantity,consumed,relinquished) values(?,?,?,9,2,3.5)",
            plant["id"],
            moved,
            order,
        )
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "check")
    fun theStoredBalanceMatchesTheLedgerAfterTheUpgrade() {
        val wrong = db.queryForList(
            """select a.plant_id,a.material_id,a.physical from stock_account a where a.physical<>(select coalesce(sum(m.quantity),0)
            from stock_movement m where m.plant_id=a.plant_id and m.material_id=a.material_id)""",
        )
        assertEquals(emptyList<Map<String, Any?>>(), wrong)
        val off = "select count(*) from stock_reservation where remaining<>quantity-consumed-relinquished"
        assertEquals(0, db.one(off, Int::class.javaObjectType))
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "check")
    fun migratesTheRecentInstallationToTheCurrentSchema() {
        for (module in migrations.modules) {
            val info = module.info()
            assertEquals(emptyList<String>(), info.pending().map { it.script })
            assertEquals(info.all().mapNotNull { it.version }.max(), info.current().version)
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "check")
    fun keepsEveryRecordOfTheRecentInstallation() {
        val before = file.readLines().associate { line -> line.substringBefore('=') to line.substringAfter('=').toLong() }
        val after = counts()
        assertEquals(before, before.mapValues { (table, _) -> after[table] })
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "check")
    fun readsEveryPlantAfterTheUpgrade() {
        val plants = db.queryForList("select id, group_id from plant")
        assertTrue(plants.isNotEmpty())
        for (plant in plants) {
            val id = plant["id"] as String
            execution.board(PlantId(id), Actor("ensaio", "leitura"))
            ledger.list(GroupId(plant["group_id"] as String), PlantId(id))
        }
    }

    private companion object {
        /** Tabelas que guardam chaves de permissão. */
        val RIGHTS = setOf("person_rule", "access_team_right", "access_profile_right")
    }
}
