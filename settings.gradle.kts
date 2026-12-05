// Cada módulo aplica um plugin de convenção de build-logic (erp.kotlin, erp.spring, erp.app); a raiz não tem build.gradle.kts.
pluginManagement { includeBuild("build-logic") }
rootProject.name = "erp-industrial"
include(":erp:app")
include(":tools:mutation-filter")
