// A Fábrica: os setores com os parâmetros e o horário de trabalho das equipes. As tabelas dela nascem em db/platform.
plugins { id("erp.spring") }

dependencies {
    api(project(":platform:plant-api"))
    implementation(project(":platform:kernel"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("tools.jackson.module:jackson-module-kotlin")
}
