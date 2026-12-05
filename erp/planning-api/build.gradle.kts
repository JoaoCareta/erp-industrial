// O contrato do Planejamento que os outros contextos usam: consultas de montagem e os fatos publicados. Sem Spring.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
    api(project(":erp:stock-api"))
}
