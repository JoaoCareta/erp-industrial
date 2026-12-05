plugins {
    kotlin("jvm") version "2.3.20"
    kotlin("plugin.spring") version "2.3.20"
    application
    jacoco
    id("org.jlleitschuh.gradle.ktlint") version "13.1.0"
    id("dev.detekt") version "2.0.0-alpha.7"
    id("info.solidsoft.pitest") version "1.19.0"
}

repositories { mavenCentral() }
application { mainClass.set("erp.ApplicationKt") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21) } }
java { targetCompatibility = JavaVersion.VERSION_21 }
// O filtro do Pitest é Java: sem isto, um JDK mais novo que o alvo recusa compilar (fonte 25, alvo 21).
tasks.withType<JavaCompile>().configureEach { options.release.set(21) }
dependencyLocking { lockAllConfigurations() }
// ADR 0007: filtro do Pitest para a checagem de nulo que o compilador Kotlin insere em retornos de código Java.
val mutationFilter by sourceSets.creating
dependencies {
    implementation(platform(libs.spring.boot.dependencies))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation(kotlin("reflect"))
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    runtimeOnly("org.flywaydb:flyway-mysql")
    runtimeOnly("org.mariadb.jdbc:mariadb-java-client")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation(libs.archunit)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    "mutationFilterCompileOnly"(libs.pitest.entry)
    "pitest"(mutationFilter.output)
}
val testSuite = providers.gradleProperty("testSuite").getOrElse("all")
tasks.test {
    // RepoFiles (src/test/kotlin/erp/harness) lê os arquivos do repositório a partir daqui.
    systemProperty("erp.root", rootDir.path)
    useJUnitPlatform {
        when (testSuite) {
            "unit" -> includeTags("unit")
            "architecture" -> includeTags("architecture")
            // Os retratos (Tarefa 0.3 da modularização) leem o banco recém-semeado: rodam sozinhos, antes de quem grava.
            "portrait" -> includeTags("portrait")
            "integration" -> excludeTags("unit", "architecture", "portrait")
            "all" -> excludeTags("portrait")
            else -> error("Unknown test suite: $testSuite")
        }
    }
}
jacoco { toolVersion = "0.8.14" }
ktlint { version.set("1.7.1") }
// Mutação noturna sobre o domínio, com os testes unitários (workflow mutation.yml).
pitest {
    pitestVersion.set("1.30.2")
    junit5PluginVersion.set("1.2.3")
    // Tarefa 1.5 da modularização: -PpitTargets e -PpitTests (lista separada por vírgula) simulam um módulo só.
    fun listProperty(name: String, default: List<String>) =
        providers.gradleProperty(name).map { it.split(",").map(String::trim).filter(String::isNotEmpty) }.orElse(default)
    targetClasses.set(listProperty("pitTargets", listOf("erp.*.domain.*", "erp.shared.kernel.*")))
    targetTests.set(listProperty("pitTests", listOf("erp.*")))
    includedGroups.set(listOf("unit"))
    threads.set(Runtime.getRuntime().availableProcessors())
    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports.set(false)
    mutationThreshold.set(providers.gradleProperty("mutationThreshold").map(String::toInt).orElse(0))
}
detekt {
    buildUponDefaultConfig = true
    config.setFrom("detekt.yml")
    source.setFrom("src/main/kotlin")
}
tasks.jacocoTestReport {
    dependsOn(tasks.test)
    if (testSuite == "integration") {
        executionData(files("reports/unit.exec", "reports/architecture.exec"))
    }
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}
tasks.withType<dev.detekt.gradle.Detekt>().configureEach { jvmTarget = "21" }
