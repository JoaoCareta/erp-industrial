// O Painel: leitura do chão de fábrica a partir dos contratos do Planejamento, da Produção e de Terceiros. Não tem -api.
plugins { id("erp.spring") }

dependencies {
    implementation(project(":erp:planning-api"))
    implementation(project(":erp:production-api"))
    implementation(project(":erp:outsourcing-api"))
    implementation(project(":erp:stock-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:web"))
    implementation(project(":platform:access-api"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
}
