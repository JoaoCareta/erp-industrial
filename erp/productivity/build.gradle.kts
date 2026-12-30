// Produtividade: as horas das equipes contra o que cada setor produziu, e a manutenção das máquinas.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:productivity-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:web"))
    implementation(project(":platform:plant-api"))
    implementation(project(":platform:access-api"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
}
