// Cada módulo aplica um plugin de convenção de build-logic (erp.kotlin, erp.spring, erp.app); a raiz não tem build.gradle.kts.
pluginManagement { includeBuild("build-logic") }
rootProject.name = "erp-industrial"
include(":erp:app")
include(":platform:kernel")
include(":platform:persistence")
include(":platform:web")
include(":platform:access-api")
include(":platform:access")
include(":erp:engineering-api")
include(":erp:engineering")
include(":erp:stock-api")
include(":erp:stock")
include(":erp:production-api")
include(":erp:production")
include(":erp:purchasing-api")
include(":erp:purchasing")
include(":tools:mutation-filter")
