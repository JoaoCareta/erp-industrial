// Vendas: venda, expedição, devolução e estoque de kits prontos.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:sales-api"))
    implementation(project(":erp:costs-api"))
    implementation(project(":erp:stock-api"))
    implementation(project(":erp:engineering-api"))
    implementation(project(":erp:planning-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:web"))
    implementation(project(":platform:access-api"))
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}
