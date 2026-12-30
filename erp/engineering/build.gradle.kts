// A Engenharia: catálogo de itens, fichas técnicas, fotos e publicação.
plugins { id("erp.spring") }

dependencies {
    api(project(":erp:engineering-api"))
    implementation(project(":erp:productivity-api"))
    implementation(project(":platform:kernel"))
    implementation(project(":platform:persistence"))
    implementation(project(":platform:plant-api"))
    implementation(project(":platform:access-api"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation(project(":platform:web"))
}
