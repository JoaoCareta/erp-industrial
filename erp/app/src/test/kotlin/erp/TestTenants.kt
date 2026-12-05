package erp

import org.springframework.jdbc.core.JdbcTemplate

/** Grupo novo dos testes: um cliente ativo com o emissor dos tokens de teste, como a instalação cria na entrada. */
fun JdbcTemplate.createGroup(id: String, name: String = id) {
    update("insert into business_group(id,name) values(?,?)", id, name)
    update(
        "insert into tenant(group_id,issuer,jwks_uri,realm) values(?,?,?,'industrial')",
        id,
        System.getenv("OIDC_ISSUER"),
        System.getenv("OIDC_JWKS").orEmpty(),
    )
}
