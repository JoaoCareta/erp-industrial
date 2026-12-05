// Módulo com Spring: erp.kotlin, classes abertas para o Spring e as versões do BOM do Spring Boot.
plugins {
    id("erp.kotlin")
    id("org.jetbrains.kotlin.plugin.spring")
}

val libs = the<VersionCatalogsExtension>().named("libs")
dependencies {
    "implementation"(platform(libs.findLibrary("spring-boot-dependencies").get()))
}
