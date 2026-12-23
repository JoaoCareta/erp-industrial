// Compras: registro e estorno de compras, que entram no Estoque.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:purchasing-api"))
    implementation(project(":erp:stock-api"))
    implementation(project(":erp:engineering-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:web"))
    implementation(project(":platform:access-api"))
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
