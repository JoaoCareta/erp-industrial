# 0029: a quinzena sugere compra, produção e montagem pela tendência da venda descida pelas fichas

Data: 21/12/2026. Situação: aceita.

## Contexto

A fábrica compra a cada 15 dias. O cliente quer ver, no Planejamento e no Painel do turno, cinco áreas separadas (matéria-prima, subproduto, peça, produto e kit), com a tendência dos últimos 15 dias e o que comprar, produzir ou montar "se a tendência se mantiver". O resumo semanal de reposição (consumo das últimas 168 horas contra o livre, `planning/weekly` e `dashboard/current/materials`) só olhava a matéria-prima e só o passado.

O usuário decidiu em 21/12/2026 que a necessidade vem da ficha, em cascata: a venda prevista do produto e do kit desce pelas fichas publicadas até a matéria-prima.

## Decisão

- **A janela são os 15 dias da fábrica até hoje** (`Window`, `FORTNIGHT_DAYS = 15`), no fuso do calendário da fábrica, com hoje parcial. A leitura vence na próxima meia-noite da fábrica (`expiresAt`), e a tela relê sozinha.
- **A tendência é a reta de mínimos quadrados dos 15 dias** (`trend`): a inclinação por dia e a previsão dos próximos 15 no ritmo de hoje, nunca negativa. Subindo ou caindo quando a previsão passa 5% do total dos 15 dias (`STEADY_BAND`); estável dentro disso.
- **A saída de cada área:** no produto e no kit, a venda confirmada pela data da venda (`SalesHistory`, SPI que Vendas implementa; a venda cancelada sai); na matéria-prima e no subproduto, o uso real do Estoque (`MaterialBalances.uses`); na peça, o que os kits conferidos levaram (`PartAssemblies`, da Produção).
- **A necessidade desce pelas fichas** (`cascade`, em ordem de Kahn: ninguém é calculado antes de todos que o pedem). O kit pede a previsão dele; o produto pede a previsão mais o que os kits a montar pedem; peça, subproduto e matéria-prima pedem só o que as fichas de cima pedem. Sugestão = pedido − livre − em produção, nunca negativa; inteira, para cima, no subproduto, na peça, no produto e no kit (a OS só aceita inteiro; o "Por que" diz a falta exata e que a OS produz unidades inteiras), e com duas casas, arredondada para cima, no material.
- **O uso dos 15 dias da matéria-prima é só referência.** A conta da compra vem das fichas, para a matéria-prima não ser contada duas vezes (pelo uso passado e pela produção sugerida).
- **Livre e em produção:** livre é o disponível de cada estoque (material, peça pronta, acabado). Em produção é o que as OS liberadas ainda entregam: kits a conferir no produto e no kit, unidades a receber no subproduto (`InternalProductionStock.settled`). A peça não tem "em produção": ela só existe pronta no estoque de peças.
- **O Planejamento publica `PlanningFortnight`** para o Painel, que mostra as mesmas cinco áreas em tabela curta. As duas rotas (`GET planning/fortnight`, `GET dashboard/current/fortnight`) exigem `planning.open` e `stock.open`, além de `dashboard.open` no Painel.
- **A tela explica cada número.** No Planejamento, o nome do item abre "Por que …": a venda, a tendência, o que as fichas pedem, o livre, o em produção e a conta da sugestão. No Painel, o nome leva ao extrato do material ou ao Planejamento.

## Alternativas

- **Comprar pelo uso passado de cada material.** É o que o resumo semanal fazia. Não enxerga a venda subindo, nem que um produto parado deixa de pedir material.
- **Média móvel em vez de reta.** A média responde atrasada à mudança que o cliente quer ver.
- **Somar o uso passado à necessidade das fichas.** Conta a mesma matéria-prima duas vezes.
- **Uma SPI do Planejamento para cada leitura de Estoque e Produção.** O Planejamento já depende de `stock-api` e `production-api`, e a SPI faria ciclo (ADR 0002). Só Vendas, que não é dependência do Planejamento, implementa uma SPI (`SalesHistory`).

## Consequências

- Saem `planning/weekly`, `dashboard/current/materials`, `PlanningQueries.week`, `MaterialWindow` e a tela do resumo semanal. A simulação de reposição por período continua.
- Limites conhecidos: o kit perdido no roteiro não entra no em produção; a peça movida à mão não entra no uso da peça; a peça segue a última ficha dela publicada; hoje conta até agora.
- Testes que protegem a decisão:
  - Domínio: `FortnightRulesTest#trendFollowsTheLeastSquaresPaceOfToday()`, `FortnightRulesTest#steadyInsideTheBand()`, `FortnightRulesTest#useLandsOnThePlantDayAcrossDaylightSaving()`, `CascadeRulesTest#cascadeFromBundleToMaterial()`, `CascadeRulesTest#sharedInputWaitsForEveryConsumer()`, `FortnightPlanTest#theFiveAreasFollowTheCascade()` e `FortnightPlanTest#ordersStillDeliverWhatTheyHaveNotReceived()`.
  - Integração: `ProductionOrderTest#fortnightCascadesTheSalesTrendIntoTheSheets()` e `ProductionOrderTest#currentDashboardExplainsStagesAndFortnightSuggestions()`.
  - Tela: `planning-fortnight.test.tsx` e `domain-fortnight.test.ts`.

## Justificativa na documentação

A janela de 15 dias, a reta e a cascata pelas fichas são decisões do cliente. A documentação sustenta como as datas e os arredondamentos são feitos:

- [Java: LocalDate](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html): `atStartOfDay(ZoneId)` devolve o primeiro horário válido do dia naquele fuso, mesmo quando a mudança de horário pula a meia-noite. O começo da janela e o vencimento da leitura usam isso.
- [Java: RoundingMode](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/RoundingMode.html): `CEILING` arredonda em direção ao infinito positivo, para a sugestão nunca ficar abaixo da falta.
