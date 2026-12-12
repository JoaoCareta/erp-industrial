// O contrato do Estoque que os outros contextos usam: saldos, reservas, movimentos e os fatos publicados. Sem Spring; as
// anotações do Jackson tiram da resposta da API o que só a Produção lê da separação.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
    api(project(":erp:engineering-api"))
    api(libs.jackson.annotations)
}
