// O contrato da Engenharia que os outros contextos usam: itens, materiais e fichas publicadas. Sem Spring.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
}
