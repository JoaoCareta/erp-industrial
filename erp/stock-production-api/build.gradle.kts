// O contrato entre o Estoque e a Produção, nos dois sentidos: reservas, entradas de peças e o que a Produção implementa. Sem
// Spring; a anotação do Jackson tira da resposta da API a hora em que a OS recebeu a peça.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
    api(libs.jackson.annotations)
}
