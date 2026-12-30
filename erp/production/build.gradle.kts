// A Produção: ordens, roteiros, apontamentos por etapa e recebimentos.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:production-api"))
    implementation(project(":erp:stock-api"))
    implementation(project(":erp:stock-production-api"))
    implementation(project(":erp:engineering-api"))
    implementation(project(":erp:productivity-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:web"))
    implementation(project(":platform:plant-api"))
    implementation(project(":platform:access-api"))
    implementation("tools.jackson.module:jackson-module-kotlin")
}
