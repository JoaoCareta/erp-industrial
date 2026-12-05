// Custos: custo industrial, taxas por etapa, canais de venda e simulação de preço.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:costs-api"))
    implementation(project(":erp:production-api"))
    implementation(project(":erp:engineering-api"))
    implementation(project(":erp:purchasing-api"))
    implementation(project(":erp:stock-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:web"))
    implementation(project(":platform:access-api"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
