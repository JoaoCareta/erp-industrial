package erp

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource

/**
 * Os lançamentos só aceitam inclusão (migração V62). Para simular um dado legado ou limpar o que um teste criou,
 * remove os triggers das tabelas, executa a mudança e os recria iguais. A API dos testes usa uma conta só de dados,
 * então os triggers são lidos e trocados pela conta dona do esquema (a das migrações).
 */
fun <T> JdbcTemplate.rewritingLedger(vararg tables: String, change: () -> T): T {
    val owner = schemaOwner()
    val triggers = tables.flatMap { table ->
        owner.queryForList(
            """select trigger_name,action_timing,event_manipulation,action_statement from information_schema.triggers
            where trigger_schema=database() and event_object_table=?""",
            table,
        ).map { row ->
            "${row["trigger_name"]}" to
                "create trigger ${row["trigger_name"]} ${row["action_timing"]} ${row["event_manipulation"]} on $table for each row " +
                row["action_statement"]
        }
    }
    check(triggers.isNotEmpty()) { "Tabela sem triggers de lançamento: ${tables.toList()}" }
    triggers.forEach { (name, _) -> owner.execute("drop trigger $name") }
    try {
        return change()
    } finally {
        triggers.forEach { (_, ddl) -> owner.execute(ddl) }
    }
}

/** Conta dona do esquema, a das migrações; sem a separação (fora da verificação), a mesma da API. */
fun schemaOwner() = JdbcTemplate(
    DriverManagerDataSource(
        System.getenv("DB_URL"),
        System.getenv("DB_MIGRATE_USER") ?: System.getenv("DB_USER"),
        System.getenv("DB_MIGRATE_PASSWORD") ?: System.getenv("DB_PASSWORD"),
    ),
)
