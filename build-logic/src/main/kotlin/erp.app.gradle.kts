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
val detektSelfTest = tasks.register("detektLayersSelfTest") {
    val report = detektFixtures.flatMap { it.reports.checkstyle.outputLocation }
    dependsOn(detektFixtures)
    doLast {
        val found = report.get().asFile.readText()
        listOf("CyclomaticComplexMethod", "ComplexCondition", "MagicNumber").forEach { rule ->
            check("detekt.$rule" in found) { "A passada das camadas não acusou $rule em src/test/detekt" }
        }
    }
}
tasks.named("detekt") { dependsOn(detektSelfTest) }
