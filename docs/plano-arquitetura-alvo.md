# Plano de conformidade arquitetural — DDD, Clean Architecture e Clean Code

> **Registro.** Este plano já foi executado ou substituído, e os nomes de classe e de arquivo são os da época. O que o ERP faz hoje está no [mapa de comportamento](comportamento/), e as decisões que valem, nos [ADRs](adr/README.md); onde este texto disser outra coisa, valem eles.

Este plano aproxima o código da decisão da [seção 1 do plano mestre](plano-mestre.md#1-domínio-arquitetura-e-padrões). Essa decisão estabelece um domínio em Kotlin puro, casos de uso que coordenam as operações, adaptadores de persistência e HTTP, propriedade de dados por contexto, o agregado `ProductionOrder` com máquina de estados, objetos de valor para quantidade e dinheiro, e eventos de domínio. O levantamento foi feito em 02/12/2026, sobre o commit `906c2eb` e as alterações locais da branch `codex/composicao-cancelamento-preco`.

**Regra de execução.** Cada etapa é uma refatoração que preserva o comportamento. Os testes de integração atuais chamam a API por `MockMvc`, então sobrevivem à troca das camadas internas e servem de rede de segurança. Nenhuma etapa altera o contrato `docs/openapi.json`. Quando uma etapa exigir mudança de contrato, ela vira um PR próprio.

## 1. Diagnóstico

| # | Princípio | Situação encontrada | Evidência |
|---|---|---|---|
| D1 | Clean Arch: dependência aponta para o domínio | Serviços misturam SQL, JSON, regra de negócio e erro HTTP. Só existe um pacote `domain`, `engineering/domain/Sheet.kt`. | `Stock.record`, `ProductionOrders.create/close/release` |
| D2 | Clean Arch: controller fino | 15 controllers contêm `JdbcTemplate`, `@Transactional` e regra de negócio. | `Reconciliation`, `Outsourcing`, `Planning`, `AssemblySeparations`, `SaleFulfillment`, `SalesApi`, `Purchases`, `OperationalAccess`, `Accounts`, `Dashboard`, `Management`, `FinishedReceipts` e outros |
| D3 | Clean Arch: HTTP fora do núcleo | `ResponseStatusException` aparece 65 vezes em 28 arquivos. `Access` recebe `Jwt` do Spring Security. | `Access.check(jwt, ...)` e todos os `conflict()` locais |
| D4 | DDD: agregados e invariantes | `ProductionOrder` é um registro de dados sem comportamento. Os estados são strings (`"draft"`, `"released"`, `"closed"`, `"pending"`, `"applied"`, `"cancelled"`, `"returned"`) comparadas em 17 pontos. | `ProductionOrders.kt:33`, `Reconciliation.kt:78`, `FinishedReceipts.kt:45` |
| D5 | DDD: propriedade dos dados | Contextos leem e gravam tabelas de outros contextos por SQL. O ArchUnit não detecta isso porque o acoplamento passa pelo banco. | Ver a tabela da seção 1.1 |
| D6 | DDD: objetos de valor | `plant`, `group`, `issuer` e `subject` circulam como `String`. Quantidades transitam como `String` dentro do núcleo. Três tipos de ator duplicados: `OrderActor`, `stock.Actor` e `jwt.subject` solto. | `OrderMaterial.perKit/required`, `Consumption.quantity`, `Movement.quantity` |
| D7 | DDD: linguagem ubíqua | A URL diz `units/{plant}`, o banco diz `plant`, a interface diz "unidade" e "fábrica". `Recount`, `Correction` e `Reconciliation` nomeiam o mesmo conceito. Classes com nome de módulo (`Stock`, `Planning`, `Catalog`, `Sheets`, `Costing`) não dizem o que fazem. | `Reconciliation.kt`, `Planning.kt` |
| D8 | DDD: regra explícita | A etapa de corte é encontrada pelo texto do nome (`contains("cort")` ou `contains("laser")`). | `Sheet.kt` em `PieceLine.minutesPerKit` |
| D9 | DDD: eventos | O painel recebe o sinal de mudança por um interceptor HTTP que adivinha a escrita pela URL, e não por evento de domínio. | `DashboardWriteNotifications` |
| D10 | Clean Code: duplicação | A regex `\d{1,12}(\.\d{1,6})?` aparece 4 vezes. Há três validadores de inteiro em `JsonNode` (`integerAtLeast`, `count`, `quantity`) e o padrão de idempotência "procura replay, compara e lança conflito" se repete em cerca de 12 comandos. | `Costing.kt:21`, `InternalOrderCosts.kt:31`, `ExecutionApi.kt:17`, `StockApi.kt:16` |
| D11 | Clean Code: funções e parâmetros | `Stock.record` tem 9 parâmetros e mais de 40 linhas. `StockReservations.consume` tem 9 parâmetros. `Sheets.checkSheet` retorna `Map<String, Any>`. `Sheets.version` devolve `JsonNode` mutado. | `Stock.kt`, `Sheets.kt` |
| D12 | Clean Code: forma | Não há formatador nem lint no Kotlin e no TypeScript. Há linhas com mais de 150 colunas, espaçamento inconsistente, `!!`, números mágicos (`500`, `25_000L`, `"America/Sao_Paulo"`) e enums em minúsculas para casar com o banco. | Todo o código |
| D13 | Erros | `IllegalArgumentException` vira 400, inclusive quando é erro de programação. `DuplicateKeyException` sempre responde "Código já cadastrado", mesmo vindo de outra tabela. | `Application.kt` em `Errors` |
| D14 | Tempo | `utc_timestamp(6)` no SQL e `LocalDateTime.now` no código. O relógio não pode ser controlado nos testes. | `ProductionOrders`, `OrderExecution` |
| D15 | Endpoint no contexto errado | O custo do intermediário (`/costs/internal-orders`) é atendido por `production.InternalCostsApi`. | `InternalCostsApi.kt` |
| D16 | Testes | Só `SheetTest` roda sem Spring. `ProductionOrderTest` tem 1.700 linhas e 55 testes. O cenário de teste é montado com `insert` SQL direto. O teste de contrato confere rotas, não schemas. | `erp/app/src/test/kotlin/erp` |
| D17 | Frontend | São 17 problemas próprios (F1 a F17). | [Seção 7.1](#71-diagnóstico) |

### 1.1 Tabelas usadas fora do contexto dono

| Tabela | Dono | Também acessada por | Correção |
|---|---|---|---|
| `production_order` | production | stock, planning, outsourcing | Consulta pela fachada `production.api` |
| `stock_movement` | stock | purchasing (grava), dashboard (lê) | Compras chama `stock.api`. O painel lê pela consulta publicada pelo Estoque. |
| `finished_kit_receipt` | production | planning | `production.api` |
| `external_lot_balance` | outsourcing | production | `outsourcing.api` (kits pendentes por OS) |
| `effective_action`, `plant_calendar` | access | dashboard | `access.api` |
| `material_purchase` | purchasing | dashboard | `purchasing.api` |
| `item`, `publication` | engineering | consultas com `join` em engineering | Ficam dentro de engineering |

## 2. Arquitetura-alvo

### 2.1 Pacotes por contexto

```
erp/
  shared/
    kernel/          Kotlin puro: PlantId, GroupId, ActorRef, Quantity, Money, Reason, RequestKey, DomainError, DomainEvent
    application/     UseCase, Idempotency, Clock (porta), TransactionBoundary (anotação própria)
    adapters/web/    ErrorHandler, Principal → ActorRef, JSON estrito, @RequiresAction
    adapters/events/ publicação de eventos após o commit
    config/          SecurityConfig, Readiness
  <contexto>/
    domain/          agregados, entidades, objetos de valor, políticas, eventos e erros. Sem Spring, sem java.sql, sem Jackson.
    application/
      port/in/       um caso de uso por comando ou consulta (interface + comando + resultado)
      port/out/      repositórios e gateways para outros contextos
      service/       implementação dos casos de uso, com @Transactional e ordem de bloqueios
    adapters/
      web/           controller, DTO de requisição e resposta, mapeamento
      persistence/   Jdbc<Agregado>Repository, row mappers, SQL
      gateway/       implementação da porta out que chama a api de outro contexto
    api/             contrato publicado: fachada + DTOs que outros contextos podem usar
```

### 2.2 Regras verificáveis

| Regra | Como verificar |
|---|---|
| `domain` não importa Spring, `java.sql`, Jackson, `application` nem `adapters` | ArchUnit `layeredArchitecture()` por contexto |
| `application` não importa `adapters`, `org.springframework.web..`, `org.springframework.jdbc..` nem `org.springframework.security..` | ArchUnit |
| `adapters.web` só chama `application.port.in` | ArchUnit |
| Um contexto só usa outro por `<outro>.api..` | ArchUnit, substituindo as listas manuais de `productionContracts` |
| `@Transactional` só aparece em `application.service` | ArchUnit `methods().that().areAnnotatedWith(...)` |
| `JdbcTemplate` só aparece em `adapters.persistence` | ArchUnit |
| O SQL de um contexto só cita as próprias tabelas | Teste que lê `docs/propriedade-tabelas.md` (tabela → contexto) e varre as strings SQL de `adapters/persistence` |
| `ResponseStatusException` não é usada | ArchUnit `noClasses().should().dependOnClassesThat().haveFullyQualifiedName(...)` |
| Sem ciclos entre contextos | Regra atual `slices().beFreeOfCycles()` |

Enquanto a migração estiver em andamento, as regras novas rodam como `FreezingArchRule` do ArchUnit. As violações atuais ficam registradas e qualquer violação nova quebra o build. Cada contexto migrado remove suas violações do arquivo congelado.

### 2.3 Fluxo de uma requisição

```
HTTP → Controller (valida o formato, converte em comando, resolve ActorRef)
     → @RequiresAction("production.release") (interceptor: Access verifica a concessão e audita a negação)
     → ReleaseProductionOrder.execute(comando)        [application, @Transactional]
         → repo.lock(plant, id)                       [porta out]
         → order.release(actor, clock.now())          [domain: invariantes, evento OrderReleased]
         → stockGateway.reserve(...)                  [porta out → stock.api]
         → repo.save(order); events.publish(...)
     → Controller mapeia o resultado para o DTO
Erro de domínio → ErrorHandler → 400/404/409 com código e mensagem em português
```

### 2.4 Decisões a registrar

1. **Manter `JdbcTemplate`.** Os bloqueios explícitos (`for update`, `lock in share mode`) e os níveis de isolamento são parte da regra. O plano mestre cita Spring Data JPA. Atualizar a seção 1 para registrar JDBC nos adaptadores.
2. **Snapshots em JSON.** A cópia da ficha dentro da OS e da publicação continua em coluna JSON. O mapeamento fica restrito ao adaptador.
3. **Mensagens.** O domínio lança `DomainError(code, params)`. O adaptador web traduz o código para português por `messages_pt_BR.properties` (`MessageSource`). Os textos atuais viram as mensagens padrão, então o contrato não muda.
4. **Linguagem.** Escolher entre `unit` e `plant` e registrar no glossário. A URL `/api/units/{plant}` só muda num PR de contrato.
5. **Eventos.** Usar eventos síncronos dentro da transação para efeitos que precisam ser confirmados juntos, e eventos `AFTER_COMMIT` para notificações como a revisão do painel. O *Transactional Outbox* entra quando houver o primeiro consumidor externo.
6. **Custo conhecido.** Interfaces de porta com uma única implementação são exigência desta arquitetura. Elas se pagam nos testes de caso de uso com fakes em memória (seção 5).

## 3. Shared kernel e infraestrutura transversal

| Item | Hoje | Alvo |
|---|---|---|
| Identificadores | `String` e `UUID` soltos | `@JvmInline value class PlantId`, `GroupId`, `ProductId`, `MaterialId`, `OrderId`, `RequestKey` |
| Ator | `OrderActor`, `stock.Actor`, `jwt.subject` | `ActorRef(issuer, subject, displayName?)` resolvido uma vez no adaptador web |
| Quantidade | `BigDecimal` + `String` + regex duplicada + `fitsMaterialLedger` | `MaterialQuantity` (DECIMAL(18,6), positiva, com `parse` e `plus`/`minus`/`times`), `KitCount` (inteiro ≥ 0 ou ≥ 1) e `Money` (escala 2, `HALF_UP`) |
| Motivo | `Reason.checked()` e `trim().length in 1..500` repetidos | `Reason.of(text)` no kernel |
| Idempotência | padrão repetido em cerca de 12 comandos | `Idempotent<T>` no kernel: `replayOrConflict(previous, command)` |
| Erros | `ResponseStatusException`, `require`, `IllegalArgumentException` | `sealed class DomainError { Invalid, NotFound, Conflict, Forbidden }` com código |
| Autorização | 77 chamadas manuais de `access.check`, sempre em pares `read` + ação | `@RequiresAction("x")` no controller. A regra "toda ação de escrita implica leitura" passa para o domínio de Access. Um teste percorre os handlers e exige a anotação em todas as rotas de `/api/units/**`. |
| Ações | strings `"production.read"` | `enum class Action` ou `value class` com catálogo vindo de `operational_action` |
| Relógio | `utc_timestamp(6)` e `LocalDateTime.now` | Porta `Clock`. O SQL recebe o instante como parâmetro. |
| JSON de entrada | `JsonNode` + validadores manuais | DTO tipado com coerção estrita do Jackson (inteiro não aceita `1.0` nem `"1"`; quantidade decimal é `String`). Confirmar a API de coerção do Jackson 3 em [versões](versoes.md). |
| Erro HTTP | `Errors` em `Application.kt` | `shared/adapters/web/ErrorHandler`: um mapeamento por `DomainError`. `DuplicateKeyException` é traduzida no repositório que conhece a tabela. |
| Notificação do painel | interceptor por padrão de URL | `@TransactionalEventListener(AFTER_COMMIT)` em `dashboard` para cada evento de domínio |

## 4. Mapeamento por contexto

Legenda: **A** agregado · **VO** objeto de valor · **UC** caso de uso · **Q** consulta · **P** porta de saída.

### 4.1 Access (identidade e acesso)

| Arquivo atual | Destino |
|---|---|
| `access/Access.kt` · `Audit` | `domain/AuditEntry` · P `AuditLog` · `adapters/persistence/JdbcAuditLog` |
| `access/Access.kt` · `Access.check/actorName` | UC `AuthorizeAction(actor, action, plant, sector?)` → `Grant`. Recebe `ActorRef`, não `Jwt`. Usado pelo interceptor `@RequiresAction`. |
| `access/Access.kt` · `Access.context` | Q `GetWorkContext`. Remover o N+1 (duas consultas por fábrica). O fuso padrão vira constante de domínio. |
| `access/Access.kt` · `Accounts` (controller com SQL) | `adapters/web/AccountsController` · Q `ListSectorTeam` · `JdbcTeamQuery` |
| `access/OperationalAccess.kt` | A `OperationalGrantDecision` (regras: ação válida, motivo, sem auto-concessão, administrador não é alvo) · UC `DecideOperationalGrant` (bloqueio da fábrica + idempotência) · Q `ListOperationalGrants` · controller sem SQL |
| — | `access/api/AccessFacade`: calendário da fábrica e ações efetivas, para o painel |

### 4.2 Engineering (engenharia de produto)

| Arquivo atual | Destino |
|---|---|
| `engineering/Catalog.kt` · `Kind`, `ItemInput`, `Item` | `domain/catalog/CatalogItem` selado: `Category`, `Unit(dimension)`, `Material(categoryId, unitId)`, `Product`, `Part`. Cada tipo valida seus vínculos. |
| `engineering/Catalog.kt` · `Catalog.save` | UC `RegisterCatalogItem`, UC `UpdateCatalogItem` · P `CatalogRepository` |
| `engineering/Catalog.kt` · `CatalogApi` | `adapters/web/CatalogController` |
| `engineering/domain/Sheet.kt` | Fica em `domain/sheet`. Trocar a busca do corte por texto por uma marca explícita na etapa (`Step(name, kind = CUTTING)`), com migração dos rascunhos. Usar `MaterialQuantity`. |
| `engineering/Sheets.kt` · `Sheets` | A `SheetDraft` (revisão otimista, `edit`, `publish`) · A `Publication` (imutável, versão) · VO `PublicationSnapshot` tipado no lugar de `Map<String, Any>` · UC `CreateDraft`, `EditDraft`, `PublishDraft` · Q `ListVersions`, `GetPublishedVersion` (DTO tipado, não `JsonNode` mutado) |
| `engineering/Sheets.kt` · `SheetApi` | `adapters/web/SheetController` |
| `engineering/ProductionCatalog.kt`, `StockCatalog.kt` | `engineering/api/` (linguagem publicada: `ProductionSheet`, `PublishedPiece`, `MaterialReference`) · leitura em `adapters/persistence` |

### 4.3 Stock (estoque)

| Arquivo atual | Destino |
|---|---|
| `stock/Stock.kt` · `Stock.record` | A `MaterialAccount` (livro-razão por material e fábrica). Métodos `open`, `receive`, `reverse(source)` e `consume(order)`. Invariantes: disponível ≥ 0, estorno único e só de abertura ou entrada, unidade compatível, estorno sem atingir unidades internas. UC `RecordOpening`, `RecordReceipt`, `ReverseMovement`. O comando substitui os 9 parâmetros. |
| `stock/Stock.kt` · `list`, `balance` | Q `ListStockMaterials`, Q `GetMaterialLedger` |
| `stock/StockApi.kt` | `adapters/web/StockController`. `IncomingStock.amount()` vira `MaterialQuantity.parse`. |
| `stock/StockReservations.kt` | A `MaterialReservation` (por OS e material: reservar, consumir, liberar o restante) · exposto em `stock/api` |
| `stock/FinishedStock.kt` | A `FinishedProductStock` (físico, retido, reservado; `KitBalance` vira VO) |
| `stock/AssemblyStock.kt` | A `AssemblySeparation`. Estado `cancelled` vira enum. |
| `stock/InternalProductionStock.kt` | A `IntermediateStock` (recebimento interno, perda, uso) |
| `stock/MaterialBalances.kt` | Q `MaterialBalanceWindow` |
| SQL sobre `production_order` | Remover. Os dados necessários vêm de `production.api` ou são gravados pelo Estoque no momento da reserva. |
| — | `stock/api/StockFacade`: `reserve`, `consume`, `releaseRemaining`, `receiveFinished`, `receivePurchase`, `availableFinished`, `intermediateAvailable` |

### 4.4 Production (produção)

| Arquivo atual | Destino |
|---|---|
| `production/ProductionOrders.kt` · `ProductionOrder` | A `ProductionOrder` com `enum OrderStatus { DRAFT, RELEASED, CLOSED }` e transições `release`, `reportStage`, `receiveKits`, `close(reason, cost?)`. A OS de intermediário vira `OrderPurpose.Intermediate(output)` ou `Assembly`, eliminando os `if (order.output != null)` espalhados. |
| `production/ProductionOrders.kt` · `create`, `release`, `close` | UC `CreateProductionOrder`, `ReleaseProductionOrder`, `CloseProductionOrder` · P `ProductionOrderRepository` · P `ReservationGateway`, `AssemblyGateway`, `CostGateway`, `OutsourcingGateway` (kits pendentes) |
| `production/ProductionOrders.kt` · `completedParts` | Q em `production/api`. Remover o ramo `legacy` com uma migração de dados que preencha `partId` nas OS antigas. |
| `production/OrderExecution.kt` · `progress()` | Serviço de domínio puro `RoutingProgress` (saldo por etapa), com teste unitário |
| `production/OrderExecution.kt` · `report` | UC `ReportStage` (bloqueio da OS → idempotência → `order.reportStage` → `ReservationGateway.consume`) · Q `GetExecution`, `GetKanbanBoard` |
| `production/ExecutionApi.kt` | `adapters/web/ExecutionController`. `ActualMaterial.consumption()` usa `MaterialQuantity.parse`. |
| `production/ProductionStages.kt` | Q `StageTotals` (modelo de leitura) |
| `production/FinishedReceipts.kt` · `KitReceipts` + controller com regra | UC `ReceiveFinishedKits` e UC `ReceiveIntermediate`. O controller só converte. |
| `production/Reconciliation.kt` (controller com SQL e `@Transactional`) | A `KitRecount` com `enum RecountState { PENDING, APPLIED }` · UC `RecountKits`, `ResolveRecount` · Q `ListRecounts`, `ListReceiptLines`. Escolher um termo único: recontagem ou correção. |
| `production/InternalCostsApi.kt` | Mover para `costs/adapters/web`. Costs consulta a OS por `production.api`. |
| `production/ProductionApi.kt` | `adapters/web/ProductionOrderController` com `@RequiresAction` |

### 4.5 Planning (planejamento)

| Arquivo atual | Destino |
|---|---|
| `planning/Planning.kt` (controller com SQL) | A `PieceAccount` (movimentos de peça com origem) · UC `MovePieces` · Q `ListPieceMovements`, `WeeklyPlan`, `Replenishment` |
| `planning/FactoryPlanning.kt` · `capacity`, `assembly` | Serviço de domínio puro `AssemblyCapacity` (com `PartBalance` como VO), com teste unitário |
| `planning/AssemblySeparations.kt` (controller com SQL) | UC `SeparateKits`, `CancelSeparation`. Usa `stock.api` e `production.api`, não as tabelas `production_order` e `finished_kit_receipt`. |

### 4.6 Outsourcing (terceirização)

| Arquivo atual | Destino |
|---|---|
| `outsourcing/Outsourcing.kt` (192 linhas, controller com tudo) | A `ExternalShipment` com remessas, retornos e complementos. A regra de cobertura por data (`covers`) vira método do agregado. · UC `DispatchToSupplier`, `ReceiveReturn`, `AddSupplement` · Q `ListShipments`, `DispatchableOrders` · P `ProductionGateway`, `StockGateway` |
| `outsourcing/PendingServices.kt` | Q `PendingServices` |
| — | `outsourcing/api`: `pendingKits(order)` para Produção |

### 4.7 Sales (vendas)

| Arquivo atual | Destino |
|---|---|
| `sales/SalesApi.kt` | A `Sale` (`enum SaleStatus`) · UC `RegisterSale`, `OpenFinishedBalance` · Q `SalesHistory`, `ProductBalances`. `JsonNode.quantity` vira `KitCount`. |
| `sales/SaleFulfillment.kt` | Métodos do agregado `Sale`: `dispatch`, `cancel`, `adjust` e `inspectReturn`. Casos de uso correspondentes. O `ReturnRecord` vira entidade do agregado. |

### 4.8 Purchasing (compras)

| Arquivo atual | Destino |
|---|---|
| `purchasing/Purchases.kt` · controller | A `MaterialPurchase` (`record`, `reverse`) · UC `RecordPurchase`, `ReversePurchase`. A entrada no estoque passa por `stock.api.receivePurchase`, sem gravar em `stock_movement`. |
| `purchasing/Purchases.kt` · `PurchaseHistory.unitCosts(method: String)` | `enum CostingMethod` em `purchasing/api` |

### 4.9 Costs (custos e precificação)

| Arquivo atual | Destino |
|---|---|
| `costs/Costing.kt` | Serviço de domínio puro `QuoteCalculator` (`Money`, `StageRate`, `Estimate`), com os exemplos da planilha em teste unitário · UC `SimulateQuote` |
| `costs/InternalOrderCosts.kt` | A `IntermediateOrderCost` (`estimate`, `finalize`) · UC `EstimateIntermediateCost`, `FinalizeIntermediateCost` · `costs/api` para Produção |
| `production/InternalCostsApi.kt` | Passa a ser `costs/adapters/web/IntermediateCostController` |

### 4.10 Dashboard (painéis)

| Arquivo atual | Destino |
|---|---|
| `dashboard/Dashboard.kt`, `Management.kt`, `CurrentDashboard.kt` | Contexto só de leitura. Q `ShiftEvents`, `ManagementPeriod`, `CurrentSituation` compõem as consultas publicadas por cada contexto (`*.api`). `shift_event` e `management_posting` continuam do painel. |
| `dashboard/FactoryChanges.kt` · `DashboardWriteNotifications` | Remover o interceptor por URL. Um listener `AFTER_COMMIT` recebe `DomainEvent(plant)` de todos os contextos e chama `FactoryChanges.changed`. |

## 5. Testes

| Camada | Tipo | Ferramenta | Meta |
|---|---|---|---|
| `domain` | Unitário puro, sem Spring, `@Tag("unit")` | JUnit 5 | 100% de linhas e branches. Cada invariante tem um caso que viola e um que passa. |
| `application` | Caso de uso com fakes em memória das portas | JUnit 5 | Fluxo feliz, idempotência, conflito e ordem de chamadas entre gateways |
| `adapters.persistence` | Integração com MariaDB real | `@JdbcTest` ou `@SpringBootTest` restrito | Bloqueios, isolamento, chaves únicas e mapeamento de JSON |
| `adapters.web` | Fatia web | `@WebMvcTest` | Validação de entrada, mapeamento de erro, `@RequiresAction` |
| Ponta a ponta | Os testes atuais via `MockMvc`, mais concorrência e os oráculos da planilha | `@SpringBootTest` | Continuam como testes de aceitação |
| Arquitetura | Regras da seção 2.2 | ArchUnit | Todas ativas e sem violações congeladas ao final |
| Contrato | Rotas e também schemas de resposta | `ContractTest` estendido | Cada DTO de resposta confere com `docs/openapi.json` |

Ações:

1. Quebrar `ProductionOrderTest.kt` (1.700 linhas) por caso de uso: criação, liberação, apontamento, recebimento, recontagem, encerramento e intermediário.
2. Trocar os `insert` SQL dos `@BeforeEach` por construtores de cenário (`TestFactory.plantWithAdmin()`, `aPublishedSheet()`) que chamam os casos de uso.
3. Um teste de autorização por rota: o usuário sem papel recebe 403 em toda rota de `/api/units/**`.
4. Medir a cobertura por contexto e por camada no JaCoCo, mantendo os mínimos do plano mestre.

## 6. Clean Code — ferramentas e convenções

| Item | Ação |
|---|---|
| Formatação Kotlin | `ktlint` no `verify.ps1` e no CI, com uma única reformatação em PR separado |
| Análise estática Kotlin | `detekt` com `LongParameterList` (máximo 5), `LongMethod` (30), `ComplexMethod`, `UnsafeCallOnNullableType` (`!!`), `MagicNumber` e `ReturnCount` |
| Enums | Constantes em maiúsculas. A conversão para o valor do banco e do JSON fica no adaptador (`@JsonValue` ou mapeamento explícito). |
| Nomes | Classe pelo papel: `ReleaseProductionOrder`, `JdbcMaterialAccountRepository`, `StockController`. Nada de `Stock`, `Planning` ou `Catalog` como serviço. |
| Funções | Um nível de abstração por função. Comandos com no máximo 5 parâmetros, usando objeto de comando. Sem `Map<String, Any>` como tipo de domínio. |
| KDoc | Mantém a regra do plano mestre: regra não óbvia, invariante e ordem de bloqueio no agregado ou no caso de uso |

## 7. Frontend

Foram lidos os 37 arquivos da antiga pasta única do front, hoje repartida em `frontend/packages/*/src` (cerca de 3.900 linhas, contando CSS), os 16 arquivos de `frontend/tests`, os 15 de `frontend/e2e` e as configurações de Vite, Vitest, Playwright e TypeScript.

### 7.1 Diagnóstico

| # | Princípio | Situação encontrada | Evidência |
|---|---|---|---|
| F1 | Clean Arch: porta de saída única | Não existe camada de API. Os caminhos são montados por concatenação de strings em 20 arquivos. O tipo `RequestApi` está em `Workspace.tsx` e todo módulo depende do shell para importá-lo. | `"production-orders/" + encodeURIComponent(id) + "/reports/" + ...` |
| F2 | Erros | `ApiError` guarda só o status e sempre diz "Operação indisponível". A mensagem que o backend envia em `{"error": ...}` é descartada. Cada tela inventa um texto genérico. | `ApiError.ts`, `Workspace.tsx` em `request` |
| F3 | Erros | `Workspace.request` transforma 401 e 403 em `Error("Acesso negado")` antes de criar o `ApiError`. Por isso o `403` das listas de recusa nunca chega aos formulários. `EntryForm` e `FinishedKits` tratam a recusa de permissão como resposta perdida e mantêm a intenção no `sessionStorage`, e a tela volta a oferecer "Reenviar" para um comando que nunca será aceito. | `EntryForm.tsx:39`, `FinishedKits.tsx:38` |
| F4 | DDD: regra com uma única fonte | O front repete regras do backend. Exemplos: a etapa de corte encontrada pelo nome (`/cort\|laser/`), o cálculo de cortes e minutos, as raias do Kanban (já calculadas em `ProductionStages`), a falta de peças na separação, a projeção do saldo na recontagem e o catálogo de nomes de ações (`actionNames`, cópia de `operational_action`). | `Engineering.tsx` em `routeMinutes`, `LaserPlanner.tsx`, `Kanban.tsx` em `lanesFor`, `AssemblyDetail.tsx`, `Recounts.tsx`, `OperationalAccess.tsx` |
| F5 | DDD: regra explícita | Há regras de apresentação inferidas do texto do cadastro: a cor da peça pelo nome (`branca`, `dourada`) e a montagem final pelo nome entre colchetes. | `CurrentSituation.tsx` em `partColor` e `LimitingPart` |
| F6 | Precisão | A quantidade de material da ficha é `number` e vai como número JSON para um `BigDecimal`, com risco de erro de ponto flutuante. Há 41 conversões com `Number(...)`. Saldos decimais do backend (`FinishedBalance.stock`) estão tipados como `number`. | `Engineering.tsx` (`Material.quantity: number`), `FinishedKits.tsx` |
| F7 | Clean Code: duplicação | O comando idempotente pendente (chave, `sessionStorage`, reenvio, recusa) tem seis implementações. As listas de status de recusa divergem (`[400,403,404,409]` e `[400,404,409,422]`). | `EntryForm`, `pending.ts`, `Production.NewOrder`, `Kanban`/`WorkDetail`, `FinishedKits`, `Stock.MaterialStock` |
| F8 | Clean Code: duplicação | A regex de decimal aparece 3 vezes. `money()` está definida 3 vezes e Compras mostra o valor cru (`"R$ " + amount`). `ReadError` existe em duas versões. | `pending.ts`, `WorkDetail.tsx`, `Stock.tsx`, `Management.tsx`, `InternalOutput.tsx`, `Sales.tsx`, `Purchasing.tsx` |
| F9 | Fronteiras | `ReadError` mora em `production/WorkDetails.tsx` e é importado por 10 arquivos de outros contextos. `industrial-table` e as classes `order-*` estão em `production.css` e são usadas por Vendas e Engenharia. O CSS é global, sem escopo. Painel e Terceiros importam `production/execution`. | `grep production/WorkDetails` |
| F10 | Navegação | A navegação usa o rótulo em português da página como chave (`open("Ordens de produção", id)`) e identificadores compostos em texto (`productId\|version`, `receiptId\|revision`, `orderId\|kit`). Sem rota na URL, recarregar a página perde a tela. O `Workspace` guarda estado de navegação de todos os módulos. | `Workspace.tsx` em `show`, `Dashboard.tsx`, `CurrentSituation.tsx`, `Management.tsx` |
| F11 | Permissões | Há 35 chamadas `actions.includes(...)` espalhadas. `Production` recebe 7 props `can*`. O painel tem um mapa próprio de permissões. A inspeção de devolução usa `stock.write` com o nome `canOpen`. | `Workspace.tsx`, `Dashboard.tsx`, `Sales.tsx` |
| F12 | Tempo | `"America/Sao_Paulo"` está fixo em 3 lugares. `currentWeek` em Planejamento ignora o fuso da fábrica recebido por prop. | `Planning.tsx:65` |
| F13 | Consistência | Há três formas de estado assíncrono (`useRead`, `run` com `notice` só em Engenharia, e `useEffect` manual em `Team`) e quatro formas de atualizar (long-poll, intervalo de 30 s, intervalo de 60 s e foco da janela). | `Dashboard.tsx`, `Planning.tsx`, `Workspace.tsx` |
| F14 | Tamanho e responsabilidade | `Engineering.tsx` (570 linhas) junta catálogo, ficha, roteiro, busca e arrasto. `Workspace.tsx` (350) junta HTTP, sessão, menu, equipe e página de Engenharia. `Production.tsx` (265) tem 4 telas. | — |
| F15 | Tipos | Os tipos são escritos à mão em cada tela e divergem entre si: `Order`, `Material` e `Product` têm formatos diferentes por arquivo. `EntryForm` trabalha com `Record<string, string>` e cada submit converte com `Number`. | Todas as telas |
| F16 | Ferramentas | Não há ESLint nem Prettier. Há uso de `!`, formatação densa e linhas com mais de 200 colunas. O `tsconfig` está em `strict`, o que é positivo. | `package.json` |
| F17 | Testes | Cada arquivo de teste monta seu próprio stub de `fetch` global e seus próprios dados. Quase todos renderizam o `Workspace` inteiro. Só `pending`, `laser` e `workbook-production` testam funções puras. O E2E usa a senha do realm fixa no código. | `tests/*.test.tsx`, `e2e/catalog.ts` |

### 7.2 Arquitetura-alvo

```
frontend/packages/<pacote>/src/   (um pacote do npm por pasta abaixo, ADR 0012)
  app/
    main.tsx            bootstrap do Keycloak
    AppShell.tsx        cabeçalho, menu e escolha de unidade
    navigation.ts       rotas tipadas sobre a History API: routes.production.order(id)
    PlantContext.tsx    fábrica, fuso e permissões (usePermission("production.release"))
  shared/
    api/schema.d.ts     gerado de docs/openapi.json
    api/http.ts         token, abort, JSON e ApiError com status e mensagem do servidor
    commands/           useIdempotentCommand: a única implementação de chave + sessionStorage + reenvio
    reads/              useRead, useSnapshotExpiry, useLiveRefresh (uma política de atualização)
    domain/decimal.ts   validação e aritmética de decimal em string (uma regex)
    format/             quantity.ts, money.ts, dates.ts (sempre com o fuso da fábrica)
    ui/                 ReadError, BackLink, StatusBadge, DataTable, EntryForm tipado, base.css
  <contexto>/           access, engineering, stock, production, planning, outsourcing, sales, purchasing, costs, dashboard
    api.ts              funções tipadas com os tipos do schema
    domain/             regras puras e rótulos, com testes
    hooks/              estado da tela
    components/         componentes de até cerca de 150 linhas
    <contexto>.css      classes com prefixo do contexto
    index.ts            só a página de entrada é exportada
```

Regras verificáveis com ESLint:

| Regra | Mecanismo |
|---|---|
| `fetch` só em `shared/api` | `no-restricted-globals` |
| `sessionStorage` e `localStorage` só em `shared/commands` e `app` | `no-restricted-globals` |
| Um contexto importa apenas `shared/*` e os próprios arquivos | `no-restricted-imports` com padrões por pasta |
| `app` importa os contextos só por `index.ts` | `no-restricted-imports` |
| Nenhuma string de rota fora de `api.ts` e `navigation.ts` | Revisão, mais um teste que procura `"/api/"` e `"production-orders/"` fora desses arquivos |
| Hooks corretos | `eslint-plugin-react-hooks` |

**Onde fica cada regra de negócio.** A regra mora no backend e o front consome o resultado. Ficam no front, em `<contexto>/domain`, apenas as simulações que precisam responder a cada tecla, como o planejamento laser, a simulação de separação e a prévia da recontagem. Essas simulações rodam contra o mesmo oráculo dos testes do backend (`erp/app/src/test/resources/workbook-oracle.json`), então qualquer divergência quebra o teste. A etapa de corte passa a vir marcada pelo backend (ver D8), e o front deixa de procurar por texto.

### 7.3 Mapeamento arquivo por arquivo

| Arquivo atual | Linhas | Destino |
|---|---|---|
| `main.tsx` | 34 | `app/main.tsx`. Endereço, realm e client do Keycloak vêm de `import.meta.env`. |
| `Workspace.tsx` · `request` | — | `shared/api/http.ts`. O 401 e o 403 viram `ApiError` com `kind: "unauthorized" \| "forbidden"`. A saída da sessão vira evento tratado pelo `AppShell`. Corrige F2 e F3. |
| `Workspace.tsx` · `Workspace`, `StationHeader`, escolha de unidade | — | `app/AppShell.tsx` + `app/PlantContext.tsx`. O `localStorage` da unidade fica em `app/plantPreference.ts`. |
| `Workspace.tsx` · `PlantWorkspace` | — | `app/AppShell.tsx` com o menu gerado de `navigation.ts` (página → permissão exigida). O cascata de ternários vira um mapa de rotas. As props `can*` saem e cada tela usa `usePermission`. |
| `Workspace.tsx` · `EngineeringPage` | — | `engineering/components/EngineeringPage.tsx`, usando `useIdempotentCommand` ou `useAction` no lugar de `run` |
| `Workspace.tsx` · `Team`, `initials` | — | `access/components/TeamRoster.tsx` · `access/domain/initials.ts` (teste unitário) · `access/api.ts` |
| `ApiError.ts` | 3 | `shared/api/http.ts`, com `status`, `code` e `message` vindos do corpo da resposta |
| `EntryForm.tsx` | 55 | `shared/ui/EntryForm.tsx` tipado por esquema de campos (`number`, `decimal`, `date`, `text`, `select`) com conversão central. A persistência passa a usar `useIdempotentCommand`. `scoped` e `ModuleProps` vão para `shared/commands`. |
| `useRead.ts` | 32 | `shared/reads/useRead.ts`, `useSnapshotExpiry.ts` e um novo `useLiveRefresh.ts` que unifica long-poll, intervalo e foco |
| `quantity.ts` | 19 | `shared/format/quantity.ts` e `shared/format/money.ts`, com `money()` única. Remove as 3 cópias. |
| `OperationalAccess.tsx` | 23 | `access/components/OperationalGrants.tsx` · `access/api.ts`. `actionNames` vem do backend (rótulo junto da ação em `operational-access`) ou de `access/domain/actionLabels.ts` conferido contra a migração por teste. |
| `style.css` | 357 | `shared/ui/base.css` (tokens, tipografia, formulários) e `app/shell.css` (cabeçalho e menu). As regras de telas específicas vão para o CSS do contexto. |
| `motion.css` | 92 | `shared/ui/motion.css` |
| `engineering/Engineering.tsx` · `Engineering` (catálogo) | — | `engineering/components/CatalogPanel.tsx` · `engineering/hooks/useCatalog.ts` · `engineering/api.ts` |
| `engineering/Engineering.tsx` · `Sheets` | — | `engineering/components/SheetPage.tsx` (versões e consulta) + `SheetEditor.tsx` (rascunho e publicação) · `engineering/hooks/useSheetDraft.ts` |
| `engineering/Engineering.tsx` · `editPublishedSheet`, `toSheet`, `routeMinutes` | — | `engineering/domain/sheetEditor.ts` (teste unitário). `routeMinutes` passa a usar a etapa marcada como corte. A quantidade de material vira `string` decimal (corrige F6). |
| `engineering/Engineering.tsx` · `PieceRouteFields`, `RouteEditor`, `standardSteps` | — | `engineering/components/RouteEditor.tsx`. As etapas padrão vêm do backend ou de `engineering/domain/standardSteps.ts`. |
| `engineering/Engineering.tsx` · `ItemSearch` | — | `shared/ui/ItemSearch.tsx` (combobox genérico com acessibilidade) |
| `engineering/LaserPlanner.tsx` | 38 | `engineering/components/LaserPlanner.tsx` + `engineering/domain/laserPlan.ts` (cortes, minutos e totais), testado contra o oráculo da planilha |
| `engineering/MaterialPreview.tsx` | 104 | `engineering/domain/csv.ts` (`parseCsv`) + `engineering/domain/materialComparison.ts` (`compareFile`) + `engineering/components/MaterialPreview.tsx` |
| `production/Production.tsx` · `Production` | — | Rotas `production/orders`, `production/orders/new` e `production/orders/:id` em `navigation.ts` |
| `production/Production.tsx` · `OrderList` | — | `production/components/OrderList.tsx`. Divergências abertas vêm de uma consulta filtrada no backend (`?state=pending`). |
| `production/Production.tsx` · `NewOrder`, `CreateForm` | — | `production/components/NewOrder.tsx` com `useIdempotentCommand` |
| `production/Production.tsx` · `OrderDetail` | — | `production/components/OrderDetail.tsx` dividido em `OrderSummary`, `OrderRelease`, `OrderMaterials`, `OrderClosure` e `PrintableRouting` · `production/domain/orderStatus.ts` (rótulos e textos por estado) |
| `production/Kanban.tsx` · `Kanban`, `Board`, `WorkCard` | — | `production/components/KanbanBoard.tsx` e `WorkCard.tsx`. `lanesFor` sai: as raias vêm do endpoint de etapas (`ProductionStages`). |
| `production/WorkDetail.tsx` | 131 | `production/components/StageWork.tsx` + `ReportForm.tsx`, com `useIdempotentCommand` e `shared/domain/decimal.ts` |
| `production/WorkDetails.tsx` · `ReadError` | — | `shared/ui/ReadError.tsx` (corrige F9) |
| `production/WorkDetails.tsx` · `MaterialTotals` | — | `production/components/MaterialTotals.tsx` |
| `production/FinishedKits.tsx` | 67 | `production/components/FinishedKitReceipt.tsx` com `useIdempotentCommand`. `stock` passa a ser decimal em string. |
| `production/InternalOutput.tsx` · `InternalReceipt` | — | `production/components/IntermediateReceipt.tsx` |
| `production/InternalOutput.tsx` · `InternalCosts` | — | `costs/components/IntermediateCost.tsx` · `costs/api.ts` (acompanha D15 no backend) |
| `production/Recounts.tsx` | 36 | `production/components/KitRecount.tsx` + `production/domain/recountPreview.ts`. O histórico vem filtrado por OS no backend. O valor composto `id\|revision` vira um objeto selecionado. |
| `production/execution.ts` | 18 | Os tipos vêm do schema. `orderNumber` vai para `production/domain/orderNumber.ts` e é exportado em `production/index.ts` para Painel e Terceiros. `stageFilter` vai para `navigation.ts`. Os formatos vão para `shared/format`. |
| `production/pending.ts` | 57 | Absorvido por `shared/commands/useIdempotentCommand.ts` com validação genérica de chave e carga. Os testes de `pending.test.ts` migram. |
| `production/production.css`, `kanban.css` | 219 · 81 | `production/production.css` com prefixo `production-`. `industrial-table`, `order-action` e `order-back` vão para `shared/ui/base.css`. |
| `stock/Stock.tsx` · `Stock`, `MaterialStock` | — | `stock/components/MaterialPicker.tsx` + `MaterialLedger.tsx` · `stock/hooks/useMaterialLedger.ts` · `stock/api.ts`. O envio usa `useIdempotentCommand`. |
| `stock/Stock.tsx` · `QuantityForm` | — | `shared/ui/DecimalField.tsx` com `shared/domain/decimal.ts` |
| `stock/Stock.tsx` · `ReadError`, `titles`, `routes` | — | Usa `shared/ui/ReadError` · `stock/domain/movementLabels.ts` · caminhos em `stock/api.ts` |
| `planning/Planning.tsx` · `Planning` | — | `planning/components/PlanningPage.tsx` + `PieceMovements.tsx` · `planning/domain/movementLabels.ts`. `productId\|version` vira objeto `{productId, version}`. |
| `planning/Planning.tsx` · `WeeklyReplenishment`, `Replenishment`, `currentWeek` | — | `planning/components/WeeklyReplenishment.tsx` e `ReplenishmentSimulator.tsx` · `shared/format/dates.ts` com o fuso da fábrica (corrige F12) |
| `planning/AssemblyDetail.tsx` | 77 | `planning/components/AssemblySeparation.tsx` + `planning/domain/separationSimulation.ts` (faltas e saldo projetado), testado contra o oráculo |
| `planning/planning.css` | 38 | `planning/planning.css` com prefixo `planning-` |
| `outsourcing/Outsourcing.tsx` · `Outsourcing`, `LotQuantities` | — | `outsourcing/components/OutsourcingPage.tsx`, `LotList.tsx` e `NewShipment.tsx`. As opções `orderId\|kit` e `orderId\|i` viram objeto. |
| `outsourcing/Outsourcing.tsx` · `LotDetail` | — | `outsourcing/components/LotDetail.tsx` + `LotReturnForm.tsx` + `LotSupplementForm.tsx` |
| `outsourcing/Outsourcing.tsx` · `shipmentWeek` | — | `shared/format/dates.ts` (`isoWeek`, teste unitário) |
| `outsourcing/lots.css` | 21 | `outsourcing/outsourcing.css` com prefixo |
| `sales/Sales.tsx` · `Sales` | — | `sales/components/SalesPage.tsx`, `FinishedStockTable.tsx` e `SalesHistory.tsx` · `sales/domain/saleStatus.ts` |
| `sales/Sales.tsx` · `SaleOperations` | — | `sales/components/SaleDispatches.tsx`, `ReturnInspection.tsx` e `CommercialAdjustment.tsx`. `canInspect` passa a usar uma ação própria ou fica documentado como `stock.write`. |
| `purchasing/Purchasing.tsx` | 44 | `purchasing/components/PurchasesPage.tsx`, `PurchaseForm.tsx` e `PurchaseHistory.tsx` · `money()` compartilhado. O filtro de histórico vai para o backend quando o volume crescer. |
| `costs/Costs.tsx` | 48 | `costs/components/PriceSimulation.tsx` + `QuoteBreakdown.tsx` · `costs/api.ts`. `product\|version` vira objeto. |
| `dashboard/Dashboard.tsx` | 66 | `dashboard/components/ShiftDashboard.tsx` + `PeriodMovements.tsx` · `dashboard/domain/eventKinds.ts` (rótulos + permissão por tipo) · atualização por `useLiveRefresh` |
| `dashboard/CurrentSituation.tsx` | 113 | `dashboard/components/CurrentSituation.tsx`, `SnapshotBlock.tsx` e `AssemblyCapacityCard.tsx`. `Grid` vai para `shared/ui/DataTable.tsx`. A cor da peça e a montagem final passam a vir como atributos do cadastro (corrige F5). |
| `dashboard/Management.tsx` | 25 | `dashboard/components/ManagementIndicator.tsx` com `money()` compartilhado |
| `dashboard/useDashboardChanges.ts` | 41 | `shared/reads/useLiveRefresh.ts` (long-poll com recuo e pausa quando a aba fica oculta) |
| `dashboard/dashboard.css` | 84 | `dashboard/dashboard.css` com prefixo |

### 7.4 Testes do frontend

| Camada | Tipo | Meta |
|---|---|---|
| `shared/domain`, `shared/format`, `<contexto>/domain` | Unitário puro, sem DOM | 100%. As simulações rodam contra `workbook-oracle.json`. |
| `shared/commands`, `shared/reads`, `shared/api` | Hook e cliente com `fetch` falso | Reenvio, recusa, 401/403, abort e mensagem do servidor |
| `<contexto>/components` | Componente com um `ApiClient` falso injetado por contexto React, sem `vi.stubGlobal("fetch")` | Fluxos de cada tela |
| `app` | Integração do shell | Escolha de unidade, menu por permissão e rotas |
| E2E | Playwright por jornada, com page objects em `e2e/pages/` | Credenciais do realm sintético por variável de ambiente |

Ações:

1. Criar `tests/support/` com `fakeApi.ts`, `fixtures.ts` (fábrica, contexto e permissões) e `renderWithPlant.tsx`, substituindo os stubs repetidos nos 6 arquivos que trocam o `fetch` global.
2. Organizar os testes por contexto (`tests/production/...`), espelhando `src/`.
3. Configurar no Vitest o mínimo de 90% por pasta de contexto, conforme o plano mestre.
4. No CI, gerar `schema.d.ts` e falhar se houver diferença com o arquivo versionado.

### 7.5 Sequência do frontend

| Ordem | Etapa | Tamanho | Saída verificável |
|---|---|---|---|
| 9a | ESLint, Prettier e reformatação única (dentro da etapa 0) | P | `npm run lint` no CI |
| 9b | `shared/api` com tipos gerados e `ApiError` com mensagem (corrige F2 e F3) | M | Nenhum `fetch` fora de `shared/api` |
| 9c | `shared/commands/useIdempotentCommand` substituindo as 6 implementações | M | Nenhum `sessionStorage` fora de `shared/commands` |
| 9d | `shared/ui`, `shared/format` e `shared/domain/decimal` (`ReadError`, `money`, regex única, fuso) | P | Nenhum import de `production/` fora de `production/` e `app/` |
| 9e | `app/` com `AppShell`, `PlantContext`, `usePermission` e `navigation.ts` com rotas na URL | M | Recarregar a página mantém a tela. Nenhum `open("Rótulo", ...)`. |
| 9f | Divisão por contexto, na mesma ordem do backend (Engenharia, Estoque, Produção, demais) | G | Cada contexto obedece às regras de import |
| 9g | Regras duplicadas: raias e etapa de corte vindas do backend, simulações testadas contra o oráculo | M | Nenhuma busca de regra por texto (`/cort\|laser/`, cores, montagem final) |

Correções que podem sair antes da refatoração, por serem defeitos e não só arquitetura:

- O 403 vira "resultado pendente" nos formulários (F3).
- A mensagem do backend é descartada (F2).
- A quantidade de material da ficha é enviada como número de ponto flutuante (F6).
- A semana de reposição ignora o fuso da fábrica (F12).

## 8. Sequência

Cada etapa é um PR. Tamanho: **P** até 1 dia, **M** de 2 a 4 dias, **G** uma semana ou mais.

| Ordem | Etapa | Tamanho | Saída verificável |
|---|---|---|---|
| 0 | Ferramentas: ktlint, detekt, ESLint, Prettier e reformatação única | M | `verify.ps1` falha em código fora do padrão |
| 1 | Regras ArchUnit da seção 2.2 em modo congelado e teste de propriedade das tabelas | P | Uma violação nova quebra o build |
| 2 | Shared kernel: `DomainError` + `ErrorHandler`, `ActorRef`, `PlantId`/`GroupId`, `MaterialQuantity`, `KitCount`, `Money`, `Reason`, `Clock` | M | Zero `ResponseStatusException`. Regex e validadores de `JsonNode` removidos. |
| 3 | Autorização por `@RequiresAction` + teste por rota | M | Zero `access.check` em controllers |
| 4 | Engineering, contexto-piloto: estabelece o molde das camadas | M | Contexto sem violações congeladas |
| 5 | Stock: `MaterialAccount`, reservas, produto acabado, intermediário e `stock.api` | G | Purchasing e Production usam só `stock.api` |
| 6 | Production: agregado `ProductionOrder`, `RoutingProgress`, `KitRecount` e mudança de `InternalCostsApi` para Costs | G | Estados como enum. Nenhum SQL sobre tabelas de outros contextos. |
| 7 | Outsourcing, Planning, Sales, Purchasing e Costs (um PR por contexto) | 5 × M | Cada contexto sem violações congeladas |
| 8 | Access e Dashboard: consultas publicadas e eventos `AFTER_COMMIT` no lugar do interceptor | M | Interceptor removido |
| 9 | Frontend, nas etapas 9a a 9g da [seção 7.5](#75-sequência-do-frontend) | G | Regras de import do ESLint verdes e tipos gerados conferidos no CI |
| 10 | Remover o arquivo de violações congeladas e passar as regras para o modo estrito | P | ArchUnit estrito e verde |

As etapas 0 a 3 são transversais e destravam o resto. Da etapa 4 em diante, cada contexto segue o roteiro abaixo.

## 9. Roteiro por contexto (definição de pronto)

1. Escrever os testes unitários das regras atuais do contexto, a partir do comportamento existente, antes de mover código.
2. Criar `domain`: agregados, VOs, enums de estado, erros e eventos. Mover as regras dos serviços e controllers.
3. Criar `application`: portas `in` e `out` e um caso de uso por comando, com `@Transactional` e a ordem de bloqueios documentada em KDoc.
4. Criar `adapters/persistence` com o SQL atual sem mudar as consultas.
5. Reduzir o controller a conversão de DTO e chamada de caso de uso.
6. Publicar `api/` e trocar os consumidores de outros contextos.
7. Remover as violações do contexto do arquivo congelado do ArchUnit.
8. Rodar `./scripts/verify.ps1`. Integração, concorrência, oráculos da planilha e E2E passam sem alteração, e o OpenAPI continua igual.
9. Atualizar o glossário e o mapa de contextos no plano mestre.

## 10. Estado da execução

Todas as etapas da seção 8 foram executadas na branch `refactor/arquitetura-limpa`, sem mudar o contrato OpenAPI (`ContractTest` e `ResponseContractTest` verdes).

**Backend**
- Os dez contextos seguem `api` / `domain` / `application` / `adapters/{web,persistence}`. A ponte `erp.access.Access` e todo `ResponseStatusException` foram removidos. Controllers recebem `PlantAccess` por `@RequiresAction`.
- `BoundariesTest` roda em modo estrito, sem arquivo de violações congeladas. Ele verifica que:
  - outro contexto só é acessado pela `api`;
  - não há ciclos entre contextos;
  - o domínio não depende de Spring, JDBC, Jackson, aplicação ou adaptadores;
  - `@Transactional` só aparece em `application`;
  - JDBC só aparece em `adapters.persistence`;
  - `@RestController` só aparece em `adapters.web`;
  - Spring Security só aparece no web;
  - todo enum implementa `Keyed` e nenhuma rota recebe enum como parâmetro (o controlador recebe o texto e chama o `parse`);
  - a fábrica trafega como `PlantId`;
  - todo teste sem Spring leva `@Tag`.
- `TableOwnershipTest` fixa o dono de cada tabela e visão. Só o adaptador desse contexto pode citá-la em SQL.
- **Dependências entre contextos (SPI):**
  - Produção publica `ExternalKitBacklog` e `InternalCostGate`; Terceirização e Custos os implementam.
  - Os implementadores (`OutsourcedKits`, `InternalCostLedger`) dependem só do próprio repositório, para não formar ciclo com `ProductionOrders`.
- **Painel:**
  - Os comandos publicam um fato de negócio (`PlantEvent` na `api` do contexto) ou `CatalogChanged` (shared kernel). `PlantChangeRelay` avisa os clientes em `AFTER_COMMIT`; isso substitui o interceptor de URLs. O fato sai depois da gravação e nunca numa repetição idempotente; o `FactDiscipline` cerca todo método `@Transactional` nos testes de integração e falha se a ordem for outra.
  - Os eventos do turno vêm só da visão `shift_event`. A V47 passou a incluir `record_id` nela.
  - As concessões e o fuso vêm de `access.api.PlantDirectory`.
- A negativa de acesso é gravada por `DenialAudit` (`REQUIRES_NEW`, na aplicação). A prontidão lê o Flyway, sem SQL fora da persistência.
- ktlint 1.7.1 (`.editorconfig`, estilo `intellij_idea`, 140 colunas) roda no CI e no `verify.ps1`. `DomainRulesTest` e `StockDomainTest` cobrem as regras puras.
- **Cobertura:** 99% das linhas e 91% dos ramos.

**Decisões que mudaram em relação à seção 2.4**
- **Linguagem:** o código usa `plant`. A rota continua `/api/units/{plant}`. Os termos estão no [glossário](glossario.md).
- **Mensagens:** o domínio lança `DomainError` já com o texto em português, na linguagem da fábrica, em vez de código + `MessageSource`. A interface mostra a mensagem do servidor sem tradução. Só haverá códigos quando surgir uma segunda língua.
- **Detekt:** ficou de fora desta branch porque a versão estável não suportava Kotlin 2.3. Entrou na rodada seguinte (`refactor/arquitetura-10-de-10`) com a 2.0.0-alpha.7 e o `detekt.yml`, no estágio Fast e no job de qualidade do CI.
- **Mutação:** também da rodada seguinte. Pitest no domínio e no núcleo do backend e Stryker no domínio do front, com piso de 90% no workflow noturno ([ADR 0007](adr/0007-piso-de-mutacao.md)).

**Frontend**
- Os contextos em `frontend/packages/<contexto>/src/{domain,components,api.ts,index.ts}`.
- `shared/` contém HTTP, comandos idempotentes, formatação, sessão e UI.
- O app shell fica em `app/`.
- ESLint impõe fronteiras por `index.ts`, tamanho de arquivo, número de parâmetros e complexidade. Prettier, `tsc` (inclusive `npm run typecheck` sobre testes e E2E) e Vitest rodam no CI. Depois de um comando, as telas usam `useRead().refresh()`, que mantém os dados na tela durante a nova leitura.

**Pendências**
- Nenhuma. Os 20 E2E do Playwright passam contra o build atual (`pwsh ./scripts/verify.ps1 -Stage E2E`). Os estágios E2E e Operations agora recompilam a API e a interface antes de subir os contêineres.
