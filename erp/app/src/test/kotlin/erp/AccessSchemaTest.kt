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

    /**
     * ADR 0023: o setor marcado como corte a laser troca a marca pelos parâmetros do bloco, sem repetir o que ele já tem. O
     * setor sem a marca e o de lista cheia não mudam, e rodar de novo não muda nada.
     */
    @Test fun theCuttingMarkBecomesParametersOfTheSector() {
        val time = """{"kind":"time","name":"Tempo de corte"}"""
        val thickness = """{"kind":"number","name":"Espessura (mm)"}"""
        val full = List(20) { """{"kind":"info","name":"p$it"}""" }
        val before = mapOf(
            "laser" to listOf("""{"kind":"number","name":"Peças por placa"}""", """{"kind":"time","name":"Tempo de Corte"}"""),
            "vazio" to emptyList(),
            "cheio" to full,
            "comum" to emptyList(),
        )
        for ((id, parameters) in before) {
            db.update(
                "insert into sector(plant_id,id,name,cutting,parameters) values('eduk',?,?,?,?)",
                "v11-$id",
                "V11 $id",
                id != "comum",
                parameters.joinToString(",", "[", "]"),
            )
        }
        val correction = ResourceDatabasePopulator(ClassPathResource("db/platform/V11__access_turn_cutting_into_parameters.sql"))
        repeat(2) { DatabasePopulatorUtils.execute(correction, checkNotNull(db.dataSource)) }
        fun names(parameters: String?) = Regex(""""kind": ?"(\w+)", ?"name": ?"([^"]+)"""").findAll(parameters.orEmpty())
            .map { it.groupValues.drop(1).joinToString(":") }.toList()
        val after = before.keys.associateWith { id ->
            names(db.queryForObject("select parameters from sector where plant_id='eduk' and id=?", String::class.java, "v11-$id"))
        }
        val expected = mapOf(
            "laser" to before.getValue("laser") + thickness,
            "vazio" to listOf(thickness, time),
            "cheio" to full,
            "comum" to emptyList(),
        )
        assertEquals(expected.mapValues { names(it.value.joinToString()) }, after)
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
}
