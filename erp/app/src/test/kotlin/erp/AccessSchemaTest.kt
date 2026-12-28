package erp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.io.ClassPathResource
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.DatabasePopulatorUtils
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.util.UUID

@SpringBootTest
@Transactional
class AccessSchemaTest @Autowired constructor(private val db: JdbcTemplate) {
    @Test fun duplicateGrantsAreRejectedAtEveryScope() {
        val account = UUID.randomUUID()
        db.update(
            """insert into account (id,group_id,issuer,subject,name)
            values (?,'mundo-eduk','fixture',?,'Teste')""",
            account,
            account.toString(),
        )

        for ((plant, sector) in listOf(null to null, "eduk" to null, "eduk" to "corte")) {
            fun grant() = db.update(
                """insert into assignment (group_id,account_id,role_id,plant_id,sector_id)
                values ('mundo-eduk',?,'operator',?,?)""",
                account,
                plant,
                sector,
            )
            assertEquals(1, grant())
            assertThrows<DuplicateKeyException> { grant() }
        }
    }

    /**
     * Dia na fábrica, A1-10: o estorno do apontamento ganhou caixa própria. Quem tinha "Corrigir conferência" na unidade
     * inteira (regra pessoal sem setor ou perfil da unidade) recebe "Estornar apontamento" na unidade inteira, com a mesma
     * decisão; a correção num setor não valia e não é copiada. Rodar de novo não muda nada, e os perfis de demonstração da
     * unidade que corrigem a conferência também estornam.
     */
    @Test fun whoCorrectedReceiptsKeepsReversingReports() {
        val account = UUID.randomUUID()
        db.update(
            "insert into account (id,group_id,issuer,subject,name) values (?,'mundo-eduk','fixture',?,'Teste')",
            account,
            account.toString(),
        )
        db.update("insert into user_policy(plant_id,account_id) values('eduk',?)", account)
        for (sector in listOf(null, "corte")) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values('eduk',?,'orders.correct',?,'deny')",
                account,
                sector,
            )
        }
        val correction = ResourceDatabasePopulator(ClassPathResource("db/platform/V9__access_add_board_reverse.sql"))
        repeat(2) { DatabasePopulatorUtils.execute(correction, checkNotNull(db.dataSource)) }
        val rules = db.queryForList(
            """select concat(coalesce(sector_id,'unidade'),':',decision) from person_rule
                where account_id=? and permission_key='board.reverse'""",
            String::class.java,
            account,
        )
        assertEquals(listOf("unidade:deny"), rules)
        fun holders(key: String) = db.queryForList(
            """select r.profile_id from access_profile_right r join access_profile f on f.id=r.profile_id and f.scope='unit'
                where r.permission_key=? order by r.profile_id""",
            String::class.java,
            key,
        )
        assertTrue(holders("orders.correct").isNotEmpty())
        assertEquals(holders("orders.correct"), holders("board.reverse"))
    }

    /** ADR 0023: o corte a laser é um setor como outro qualquer, e a marca dele saiu do banco. */
    @Test fun theSectorHasNoCuttingMark() {
        fun names(table: String, column: String) = db.queryForList(
            "select $column from information_schema.$table where table_schema=database() and table_name='sector'",
            String::class.java,
        )
        val columns = names("columns", "column_name")
        assertTrue("parameters" in columns)
        assertTrue("cutting" !in columns)
        assertTrue("ck_sector_cutting" !in names("table_constraints", "constraint_name"))
    }

    @Test fun aStockAccountNeverPointsToAMaterialOfAnotherGroup() {
        // P7.5: mesmo que a aplicação misture ids, o banco recusa o material da Mundo Eduk numa unidade do grupo-demo.
        val material = UUID.randomUUID()
        db.update(
            """insert into item(id,group_id,kind,code,name,dimension,active) values(?,'mundo-eduk','unit',?,'Unidade','',true)""",
            material,
            "U-" + material,
        )
        fun open(plant: String) = db.update(
            """insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code)
            values(?,?,'U','Unidade',?,'U')""",
            plant,
            material,
            material,
        )
        assertThrows<DataIntegrityViolationException> { open("birigui") }
        assertEquals(1, open("eduk"))
        val group = db.queryForObject("select group_id from stock_account where material_id=?", String::class.java, material)
        assertEquals("mundo-eduk", group)
    }

    @Test fun oidcIdentityUsesExactStringComparison() {
        val issuer = "https://example.invalid/realms/" + UUID.randomUUID()
        db.update(
            """insert into account (id,group_id,issuer,subject,name)
            values (?,'mundo-eduk',?,'João','Teste')""",
            UUID.randomUUID(),
            issuer,
        )

        fun accounts(iss: String, sub: String) =
            db.queryForObject("select count(*) from account where issuer=? and subject=?", Int::class.java, iss, sub)
        assertEquals(1, accounts(issuer, "João"))
        assertEquals(0, accounts(issuer.uppercase(), "João"))
        assertEquals(0, accounts(issuer, "joão"))
        assertEquals(0, accounts(issuer, "Joao"))
        assertEquals(0, accounts(issuer, "João "))
    }

    @Test fun auditPreservesUtcMicrosecondsAfter2038() {
        val instant = LocalDateTime.of(2040, 6, 1, 12, 0, 0, 123456000)
        val correlation = UUID.randomUUID()
        db.update(
            """insert into access_audit(occurred_at,actor,action,target,result,reason,correlation)
            values (?,'fixture','test','fixture','allowed','fixture',?)""",
            instant,
            correlation,
        )
        assertEquals(
            instant,
            db.queryForObject(
                "select occurred_at from access_audit where correlation=?",
                LocalDateTime::class.java,
                correlation,
            ),
        )
    }

    /** Quem fez cada registro é achado pelo emissor e pelo sujeito: cada linha de um histórico repete esta busca. */
    @Test fun theAccountIsFoundByItsIndexes() {
        fun index(condition: String) = db.query(
            "explain select id from account where $condition",
            { row, _ -> row.getString("type") to row.getString("key") },
            "emissor",
            "sujeito",
        ).single()
        repeat(3) { number ->
            db.update(
                "insert into account(id,group_id,issuer,subject,name,directory_login) values(?,'mundo-eduk','emissor',?,'Teste',?)",
                UUID.randomUUID(),
                "sujeito$number",
                "login$number",
            )
        }
        db.update("update account set subject='sujeito',directory_login='sujeito' where issuer='emissor' and subject='sujeito1'")
        assertEquals("const" to "issuer", index("issuer=? and subject=?"))
        assertEquals("const" to "account_directory_login", index("issuer=? and directory_login=?"))
    }
}
