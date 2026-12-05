// O contrato do Estoque que os outros contextos usam: saldos, reservas, movimentos e os fatos publicados. Sem Spring.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
    api(project(":erp:engineering-api"))
}
