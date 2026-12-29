package erp.portrait

/**
 * Valores das variáveis de caminho da varredura HTTP. O que o `seed/demo` tem (fábricas, setor, conta) vem dele; o que
 * ele não tem (itens, ordens, vendas, compras) é um UUID fixo sem registro, e a leitura mostra o 404 ou o 400 de hoje.
 */
object RouteSamples {
    /** `eduk` (Mundo Eduk: Ana, Bia e o administrador) e `birigui` (grupo-demo: regional e gerente). */
    val plants = listOf("eduk", "birigui")

    val values = mapOf(
        "kind" to "product",
        // Ana, líder do Corte de Eduk: a única entidade com `{id}` que o seed tem é a pessoa.
        "id" to "00000000-0000-4000-8000-000000000001",
        "sector" to "corte",
        "metric" to "sales",
        "channelId" to "shopee",
        "version" to "1",
        "product" to "00000000-0000-4000-8000-00000000a001",
        "productId" to "00000000-0000-4000-8000-00000000a001",
        "materialId" to "00000000-0000-4000-8000-00000000a002",
        "key" to "00000000-0000-4000-8000-00000000a003",
        "event" to "00000000-0000-4000-8000-00000000a004",
        "requestId" to "00000000-0000-4000-8000-00000000a005",
        "dispatch" to "00000000-0000-4000-8000-00000000a006",
        "partId" to "00000000-0000-4000-8000-00000000a007",
        "intermediateProduct" to "00000000-0000-4000-8000-00000000a008",
        "part" to "00000000-0000-4000-8000-00000000a009",
        "inspection" to "00000000-0000-4000-8000-00000000a00a",
        "preventive" to "00000000-0000-4000-8000-00000000a00b",
        "person" to "00000000-0000-4000-8000-000000000001",
    )

    /** Parâmetros obrigatórios das leituras: sem eles, todas as respostas seriam o mesmo 400. */
    val queries = mapOf(
        "GET /api/units/{plant}/costs/items/{id}" to "method=last",
        "GET /api/units/{plant}/costs/products/{productId}/channels/{channelId}/outcome" to "price=2000&direct=500",
        "GET /api/units/{plant}/dashboard" to "from=2026-11-01&until=2026-11-30",
        "GET /api/units/{plant}/dashboard/management/{metric}" to "from=2026-11-01&until=2026-11-30",
        "GET /api/units/{plant}/planning/replenishment" to "from=2026-11-01&until=2026-11-30&material=${values["materialId"]}",
        "GET /api/units/{plant}/productivity" to "from=2026-11-01&until=2026-11-30",
        "GET /api/units/{plant}/productivity/maintenance" to "from=2026-11-01&until=2026-11-30",
        "GET /api/units/{plant}/productivity/people/{person}/reports" to "from=2026-11-01&until=2026-11-30",
        "GET /api/units/{plant}/purchases/summary" to "materialId=${values["materialId"]}",
    )

    /** Rotas fora da varredura, com o motivo. */
    val skipped = mapOf(
        "* /error" to "página de erro do Spring Boot: o servlet encaminha a falha para ela, ninguém a chama direto",
        "GET /api/units/{plant}/dashboard/changes" to
            "espera longa (DeferredResult) que não termina no MockMvc; provada no DashboardChangesTest e no FactoryChangesLimitTest",
    )
}
