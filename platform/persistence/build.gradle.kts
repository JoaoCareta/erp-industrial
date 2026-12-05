// O acesso ao banco comum a todo módulo: consultas JDBC e as migrações por módulo de esquema (ADR 0011).
plugins { id("erp.spring") }

dependencies {
    api(project(":platform:kernel"))
    api("org.springframework.boot:spring-boot-starter-jdbc")
    api("org.springframework.boot:spring-boot-starter-flyway")
}
