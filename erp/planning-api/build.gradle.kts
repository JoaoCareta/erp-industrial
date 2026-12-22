// O contrato do Planejamento que os outros contextos usam: consultas de montagem e da quinzena, os fatos publicados e a SPI de
// vendas por dia. Sem Spring.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
}
