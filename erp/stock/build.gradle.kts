// O Estoque: razão de materiais, saldos, reservas, separações, lotes internos e acabados.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:stock-api"))
    api(project(":erp:stock-production-api"))
    api(project(":erp:stock-planning-api"))
    implementation(project(":erp:engineering-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:web"))
    implementation(project(":platform:access-api"))
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
