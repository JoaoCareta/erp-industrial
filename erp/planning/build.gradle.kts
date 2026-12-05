// O Planejamento: semana de materiais, separação de kits e movimento de peças.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:planning-api"))
    implementation(project(":erp:stock-api"))
    implementation(project(":erp:engineering-api"))
    implementation(project(":erp:production-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:web"))
    implementation(project(":platform:access-api"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
