// Terceiros: envio, retorno e complemento de lotes a parceiros externos.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:outsourcing-api"))
    implementation(project(":erp:production-api"))
    implementation(project(":erp:stock-api"))
    implementation(project(":erp:engineering-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:web"))
    implementation(project(":platform:access-api"))
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
