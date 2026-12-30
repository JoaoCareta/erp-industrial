# 0047: o contrato guarda só o que outro contexto usa e se divide por consumidor

Data: 30/12/2026. Situação: aceita. Completa o [ADR 0012](0012-modulos-por-contexto.md) e segue, para os outros tipos, o que o [ADR 0025](0025-fato-sem-consumidor-fica-na-aplicacao.md) decidiu para os fatos.

## Contexto

O `-api` de um contexto tem teto de 250 linhas de código ([ADR 0013](0013-harness-confere-o-comportamento.md)), e a `production-api` tinha chegado a 253. Dez dos tipos dela, os da execução da OS, só a própria Produção usava. O tipo publicado sem consumidor prende o dono, que não o muda à vontade, e gasta o espaço do que os outros contextos leem.

A `stock-api` tinha 293 linhas, e quase um terço servia só à Produção. Vendas e o Painel compilavam contra as reservas e as entradas de peças, e o contrato só acusava ao passar do teto, quando dividir já era urgente.

## Decisão

- A declaração de topo de um `-api` é importada por outro contexto, ou é citada por outra que é. A que ninguém de fora alcança mora no módulo dono. O `erp:app`, que só monta os módulos, e os testes não contam como uso.
- O fato (`PlantEvent`) segue a mesma regra: o que nenhum outro contexto importa mora na `application` do dono (ADR 0025).
- A execução da OS (`Execution`, `PieceProgress`, `StageProgress`, `StageStartView`, `MaterialProgress`, `PlannedMaterial`, `PreviewField`) e o apontamento (`StageReport`, `Consumption`, `ExcessDestination`) passam ao `domain` da Produção, que faz as contas com eles. `RouteSector` passa à `application` da Engenharia, e o teto de linhas da ficha fica só em `SheetLimits.LINES`.
- O campo da execução que não vai escrito quando não se aplica é declarado por mix-in no `ProductionJson`, como o [ADR 0048](0048-dominio-sem-biblioteca-de-fora.md) pede.
- O `-api` com mais de 200 linhas que serve a mais de um contexto se divide; quem só ouve um fato dele também conta como consumidor, e o fato fica no contrato comum. O que um só consumidor usa vai para `erp/<contexto>-<consumidor>-api`, no pacote `erp.<contexto>.api.<consumidor>`. Ele continua sendo contrato do mesmo contexto: valem as regras D1 a D6 do ADR 0012, e quem decide e quem guarda ([ADR 0050](0050-mapa-de-contextos.md)) não mudam.
- O Estoque passa a ter três contratos:
  - `stock-production-api`, entre ele e a Produção: as reservas (`StockReservations`, `ReservationLine`, `OrderDebit`), as entradas de peças (`PartStockEntries` e os tipos delas) e o que a Produção implementa (`PartDemand`, `CompletedParts`, `HeldParts`, `OrderNumbers`, `WaitingOrders`);
  - `stock-planning-api`, só do Planejamento: `PartStock`, `MaterialBalances` e os saldos deles;
  - `stock-api`, o que serve a mais de um contexto ou é pequeno demais para um módulo próprio (`PurchaseOrigins`, `PricesInUse` e `MaterialUnits`, de Compras; `NegativeStock`, do Painel).
- O método segue o tipo: o que só o dono chama fica na classe ou na porta dele. O saldo do material com o extrato é do `MaterialLedgerService`, e o efeito das separações é lido na porta `Separations`.
- O tipo que passa a ter um segundo consumidor volta ao contrato comum. Um contrato pequeno não se divide só por ter um tipo de consumidor único.

## Consequências

- Nenhuma rota, consulta ou resposta muda: é troca de lugar. A `production-api` fica com 167 linhas, e a `stock-api`, com 173.
- Mudar uma reserva ou uma entrada de peças não recompila mais Vendas, Compras, Custos, Terceiros nem o Painel.
- O tipo volta ao `-api` no dia em que outro contexto precisar dele, no mesmo PR que cria o uso.
- `ModuleGraphTest.contractsHoldOnlyWhatOthersUse` protege a decisão, e `ModuleGraphTest.wideContractsSplitByConsumer` avisa antes do teto e diz quais tipos têm um consumidor só; as duas têm o caso errado no `HarnessSelfTest`. `ExecutionJsonTest` fixa os campos que aparecem e os que somem em cada tipo da execução.
- Os ADRs [0014](0014-estoque-de-pecas-no-estoque.md) e [0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md) citam na `stock-api` tipos que agora moram nos contratos divididos; a decisão deles continua.
- A regra dos tipos lê o texto: conta como uso o nome citado no corpo de uma declaração, mesmo num método que nenhum contexto chama. O método tem a sua: `BoundariesTest.contractMethodsServeOtherContexts` lê as chamadas compiladas e reprova o de uma interface do contrato que só o próprio contexto chama. Fica fora dela a interface que outro contexto implementa, porque quem a chama é o dono.

## Justificativa na documentação

O que conta como uso é decisão do projeto. A documentação sustenta o mecanismo.

- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): o tipo que aparece na assinatura pública (parâmetro, genérico, supertipo) faz parte do contrato de quem compila contra o módulo, e o que só aparece dentro dele, não. É por isso que o tipo citado por outro publicado fica, e o que ninguém alcança sai. A mudança numa dependência que o consumidor não declara não o recompila, que é o ganho de dividir.
- [Gradle: Dependency locking](https://docs.gradle.org/9.1.0/userguide/dependency_locking.html): o estado travado é um `gradle.lockfile` por projeto; por isso cada contrato novo tem o seu.
- [Jackson: mix-ins](https://github.com/FasterXML/jackson-docs/wiki/JacksonMixInAnnotations): a anotação do mix-in é ligada ao tipo pelo nome e pela assinatura do membro. É o que deixa o tipo no domínio, sem anotação, com o mesmo JSON.
