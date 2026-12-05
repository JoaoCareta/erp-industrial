// A borda HTTP comum a todo módulo: erros, segurança (JWT), JSON dos valores do kernel e prontidão.
plugins { id("erp.spring") }

dependencies {
    api(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    api("org.springframework.boot:spring-boot-starter-webmvc")
    api("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}
