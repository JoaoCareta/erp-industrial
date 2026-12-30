// O Acesso: contas, perfis, permissões por unidade, diretório e auditoria, com as migrações de db/platform.
plugins { id("erp.spring") }

dependencies {
    api(project(":platform:access-api"))
    implementation(project(":platform:plant-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:web"))
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
