// O contrato da Produção que os outros contextos usam: ordens, apontamentos, recebimentos e os fatos publicados. Sem Spring;
// as anotações do Jackson dizem como a tela recebe a ordem.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
    api(libs.jackson.annotations)
}
