// O módulo que sobe a aplicação: deploy_release.py e upload_release.py exigem bin/erp-industrial e lib/erp-industrial.jar.
plugins {
    id("erp.spring")
    application
}

application {
    mainClass.set("erp.ApplicationKt")
    applicationName = "erp-industrial"
}
base.archivesName.set("erp-industrial")

// O harness lê estes arquivos pelo caminho (RepoFiles), fora do classpath: sem declará-los, mudar o código de outro módulo ou
// um contrato deixava o teste como já feito.
tasks.test {
    val sources = rootProject.subprojects.filter { it.buildFile.isFile }.flatMap { listOf(it.buildFile, it.file("src")) }
    inputs.files(sources, rootDir.resolve("settings.gradle.kts"), rootDir.resolve("docs/openapi.json"))
        .withPropertyName("harnessSources").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(fileTree(rootDir.resolve("frontend/packages")) { exclude("**/node_modules/**") })
        .withPropertyName("harnessFrontend").withPathSensitivity(PathSensitivity.RELATIVE)
}

// O relatório JaCoCo do erp:app junta todos os módulos Kotlin: classes, fontes e execuções de cada um. É ele que
// coverage.py e o Sonar leem. tools/ fica fora: não é código do produto. As pastas que só agrupam (:erp, :platform)
// não têm build.gradle.kts.
val modules = rootProject.subprojects.filter { it != project && !it.path.startsWith(":tools") && it.buildFile.isFile }
tasks.named<JacocoReport>("jacocoTestReport") {
    modules.forEach { module ->
        dependsOn("${module.path}:classes")
        mustRunAfter("${module.path}:test")
        sourceDirectories.from(module.layout.projectDirectory.dir("src/main/kotlin"))
        classDirectories.from(module.layout.buildDirectory.dir("classes/kotlin/main"))
        // O JacocoReport ignora o arquivo que não existe: módulo sem teste na suíte pedida não grava execução.
        executionData.from(module.layout.buildDirectory.file("jacoco/test.exec"))
    }
}

// O HarnessSelfTest das passadas do detekt (ADR 0013): cada uma reprova o exemplo ruim de src/test/detekt, que não é
// compilado. Uma configuração que deixasse de acusar (regra desligada, pasta errada) apareceria aqui.
val detektFixtures = tasks.register<dev.detekt.gradle.Detekt>("detektLayersFixture") {
    config.setFrom(rootDir.resolve("detekt-layers.yml"))
    buildUponDefaultConfig = false
    setSource(files("src/test/detekt"))
    ignoreFailures = true
}
// O mesmo para o detekt.yml, que precisa dos tipos (ADR 0032): sem as bibliotecas, estas duas regras não rodam.
val detektTypedFixtures = tasks.register<dev.detekt.gradle.Detekt>("detektTypedFixture") {
    config.setFrom(rootDir.resolve("detekt.yml"))
    buildUponDefaultConfig = true
    setSource(files("src/test/detekt"))
    libraries.setFrom(configurations.named("compileClasspath"))
    ignoreFailures = true
}
val detektSelfTest = tasks.register("detektLayersSelfTest") {
    val passes = listOf(
        detektFixtures.flatMap { it.reports.checkstyle.outputLocation } to
            listOf("CyclomaticComplexMethod", "ComplexCondition", "MagicNumber"),
        detektTypedFixtures.flatMap { it.reports.checkstyle.outputLocation } to listOf("LongParameterList", "UnusedImport"),
    )
    dependsOn(detektFixtures, detektTypedFixtures)
    doLast {
        passes.forEach { (report, rules) ->
            val found = report.get().asFile.readText()
            rules.forEach { rule -> check("detekt.$rule" in found) { "O detekt não acusou $rule em src/test/detekt" } }
        }
    }
}
tasks.named("detekt") { dependsOn(detektSelfTest) }
