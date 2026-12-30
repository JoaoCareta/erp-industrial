// O contrato do Estoque que mais de um contexto usa: saldos, movimentos, separações e os fatos publicados. Sem Spring; as
// anotações do Jackson tiram da resposta da API o que só a Produção lê da separação.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
    api(project(":erp:engineering-api"))
    api(libs.jackson.annotations)
}
