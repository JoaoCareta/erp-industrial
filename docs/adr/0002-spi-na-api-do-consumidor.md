# 0002: a SPI entre contextos fica na `api` de quem consome

Data: 02/12/2026. Situação: aceita.

## Contexto

Produção precisa de dados que pertencem a outros contextos: o valor financeiro de um cartão do Kanban (Custos), os kits da OS ainda com terceiros (Terceirização), a estimativa do intermediário (Custos). Se Produção importasse a `api` desses contextos, e eles já importam a de Produção para conhecer a OS, haveria ciclo entre contextos.

## Decisão

Existem dois tipos de interface nos pacotes `erp.<contexto>.api`:

- **API do provedor:** o dono dos dados publica e implementa. Exemplos: `access.api.Authorizer`, `access.api.AccountNames` (`JdbcAccountNames`), `access.api.PlantSectors`, `costs.api.SalesChannelDirectory`, `stock.api.production.StockReservations`, `engineering.api.ProductionCatalog`.
- **SPI do consumidor:** quem precisa do dado declara a interface na própria `api`, e o contexto que tem o dado a implementa. O KDoc da interface diz quem implementa. Exemplos, todos em `production.api`:
  - `BoardFinances`, implementada por `costs.application.BoardFinanceQuery`;
  - `InternalCostGate`, implementada por `costs.application.InternalCostLedger`;
  - `ExternalKitBacklog`, implementada por `outsourcing.application.OutsourcedKits`.

A SPI usa só tipos do consumidor e do `shared/kernel` (`PlantId`, `UUID`), nunca tipos do implementador.

## Consequências

- A dependência aponta sempre do implementador para o consumidor, e o grafo de contextos continua sem ciclos: `BoundariesTest.contextsHaveNoCycles`.
- Nenhum contexto enxerga `domain`, `application` ou `adapters` de outro: `BoundariesTest.contextsSeeEachOtherOnlyThroughTheirApi`.
- Quem lê `production.api` precisa do KDoc para saber onde está a implementação; por isso a frase "Implementado por ..." é obrigatória em toda SPI.
- Trocar a assinatura de uma SPI quebra o implementador na compilação, não em produção.

## Justificativa na documentação

- [ArchUnit: fatias e ciclos](https://www.archunit.org/userguide/html/000_Index.html): a biblioteca confere dependências entre pacotes e recusa ciclos (`slices().matching(...).should().beFreeOfCycles()`), que é o que `BoundariesTest.contextsHaveNoCycles` cobra desta decisão.
- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): a dependência `implementation` não chega à compilação de quem usa o módulo. Quem lê a `api` do consumidor não enxerga, por ela, o contexto que a implementa.
