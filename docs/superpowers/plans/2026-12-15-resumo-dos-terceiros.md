# Resumo dos terceiros: plano de construção

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a tela Terceiros diz, por terceiro e por período, o que foi e voltou e quanto pagar, com os lotes que formam o total.

**Architecture:** duas leituras novas em `erp/outsourcing` (nomes de terceiros e resumo agrupado) e quatro filtros a mais na lista de lotes que já existe (`GET /outsourcing`), sem tabela nova. O SQL soma por grafia exata e unidade; o domínio junta as grafias iguais por `Text.key` e monta as linhas e o total. No front, um bloco novo na tela Terceiros lê o resumo e, com um terceiro escolhido, a lista filtrada.

**Tech Stack:** Kotlin, Spring MVC, JdbcTemplate, MariaDB; React e TypeScript.

**Spec:** `docs/superpowers/specs/2026-12-15-resumo-dos-terceiros-design.md`

## Global Constraints

- "A pagar" = valor unitário × devolvidas, só do lote com `release_event`; a soma por liberação é igual à da Gestão.
- Peças e kits nunca na mesma célula nem somados juntos.
- Preço e totais em dinheiro só com `outsourcing.data.costs` e `outsourcing.data.prices`; o resto pede `outsourcing.open`.
- Terceiro = nome digitado, igual por `Text.key`, mostrado com a grafia do lote mais recente.
- "Em aberto" = pendente de hoje (`PENDING` de `JdbcExternalLots.kt`), sem olhar o período.
- As duas datas são opcionais; início depois do fim: "A data inicial não pode ser posterior à data final".
- Padrão do `AGENTS.md`: regra no `domain`, `@Transactional` em `application`, SQL em `adapters/persistence`, sem `!!`, arquivo do front até 200 linhas.

## Review Focus

1. Grafias diferentes do mesmo terceiro ("Dobra Fácil", "dobra facil"): uma linha só, e o filtro acha os lotes das duas.
2. Período recusado ou sendo digitado: os nomes continuam no filtro, o motivo aparece junto dos campos e o resto da tela fica de pé.
3. Terceiro com mais de 100 lotes: o total cobre todos, não só a página.
4. Retorno, encerramento ou remessa nova com o resumo aberto: totais e nomes são relidos sem recarregar a tela.
5. Remessa nova com outra grafia do terceiro escolhido no filtro: o filtro continua nele, com o nome novo.

## Task 1: Regras do resumo (domínio)

**Files:** Create `erp/outsourcing/src/main/kotlin/erp/outsourcing/domain/PartnerStatement.kt`; Test `erp/outsourcing/src/test/kotlin/erp/PartnerStatementTest.kt`.

**Produces:**

- `enum class PeriodOf : Keyed { RELEASE("release"), DISPATCH("dispatch") }` com `parse` ("Escolha o período pela liberação ou pelo envio").
- `data class LotPeriod(by: PeriodOf, from: LocalDate, until: LocalDate)`, `LotPeriod.of(by: String, from: LocalDate?, until: LocalDate?)`; sem data, `BusinessDate.FIRST` e `BusinessDate.LAST_QUERY`.
- `data class Spelling(name: String, latestLot: Long)`; `class Partners(List<Spelling>)` com `names: List<String>` (ordem alfabética), `shown(name): String`, `spellings(partner): List<String>` (sem achar, o próprio texto).
- `data class UnitMovement(lots, sent, returned, lost, open: Long)` com `plus`.
- `data class PartnerMovement(partner: String, unit: ContractUnit, openLots: Long, moved: UnitMovement, payable: Money)`.
- `data class PartnerTotals(lots: Long, openLots: Long, pieces: UnitMovement?, kits: UnitMovement?, payable: Money?)`, `PartnerRow(partner, totals)`, `PartnerStatement(partners: List<PartnerRow>, total: PartnerTotals)` com `of(partners, movements)` e `withoutPrices()`.

- [ ] Testes: período com duas, uma e nenhuma data; início depois do fim; chave desconhecida; grafias juntas com a do lote mais recente; peças e kits separados e `null` sem movimento; terceiro só com serviço em aberto (0 lotes); total a pagar; `withoutPrices` sem valor em linha nenhuma nem no total.
- [ ] Rodar e ver falhar; implementar; rodar e ver passar (`gradlew :erp:outsourcing:test --tests erp.PartnerStatementTest`).

## Task 2: Consulta e rotas

**Files:** Create `application/PartnerStatements.kt` (porta `PartnerMovementRepository`, serviço `PartnerStatementService`), `adapters/persistence/JdbcPartnerMovements.kt`; Modify `JdbcExternalLots.kt`, `OutsourcingService.kt`, `OutsourcingController.kt`; Test `erp/app/src/test/kotlin/erp/PartnerStatementFlowTest.kt`, `UnitFieldProjectionTest.kt`, `TenantIsolationTest.kt`.

**Consumes:** tipos da Task 1. **Produces:**

- `PartnerMovementRepository.partners(plant): Partners`, `.movements(plant, period): List<PartnerMovement>`.
- `GET /api/units/{plant}/outsourcing/partners` → `List<String>`.
- `GET /api/units/{plant}/outsourcing/statement?by=&from=&until=` → `PartnerStatement` (`by` padrão `dispatch`).
- `GET /api/units/{plant}/outsourcing` aceita também `partner`, `by`, `from`, `until`; `data class LotQuery(search: String?, partner: String?, period: LotPeriod)`.

- [ ] Teste de fluxo: peças completas com complemento, kits encerrados com perda, lote aberto, duas grafias; o total do período por liberação é igual ao da Gestão (`dashboard/management/outsourcing`); por envio, o aberto entra nas quantidades e não no valor; início depois do fim dá 400; lista filtrada por terceiro acha as duas grafias.
- [ ] Sem custos ou preços, nenhum valor na resposta; outra unidade dá 403 e não aparece.
- [ ] Rodar e ver falhar; implementar; rodar e ver passar.

## Task 3: Tela

**Files:** Create `frontend/packages/outsourcing/src/domain/statement.ts`, `components/PartnerStatement.tsx`, `components/StatementTable.tsx`; Modify `api.ts`, `lots.css`, `OutsourcingPage.tsx`, `packages/shared/src/ui/{entryValues.ts,EntryInput.tsx}`; Test `frontend/tests/partner-statement.test.tsx`, `frontend/tests/domain-operations.test.ts`.

**Produces:** `EntryField.suggestions?: string[]` (`<datalist>` nativo); `PartnerStatement({ names, open, revision })`, com `open(id)` abrindo o lote no Detalhe e `revision` relendo o resumo.

- [ ] Testes: abre com "Todos", liberação, do primeiro dia do mês a hoje; cabeçalho em dois níveis; "—" sem movimento; clicar no terceiro mostra os lotes e o total dele; clicar no lote abre o detalhe; "Ainda não liberado" e "Serviço sobre peças devolvidas"; sem valor na resposta, sem as duas colunas; período recusado; vazio ("Nenhum lote liberado no período." e "Nenhum lote enviado no período."); sugestões na remessa; os cinco itens do Review Focus que são da tela.
- [ ] Rodar e ver falhar; implementar; rodar e ver passar (`npx vitest run tests/partner-statement.test.tsx`, lint, tipos).

## Task 4: Documentos, retratos, validação e PR

- [ ] `docs/openapi.json` e `npm run api:types`; `docs/comportamento/terceiros.md` (tela, rotas, regras, limite do retorno lançado com atraso); `docs/glossario.md` ("Resumo por terceiro", "Em aberto hoje").
- [ ] Sistema local de pé, um agente valida como usuário; corrigir o que aparecer.
- [ ] `./scripts/verify.ps1 -Stage Fast`, depois `-Stage All -Base origin/master`, com `-Stage Portraits -Update` no meio; uma revisão nova da branch inteira; commit, push e PR com auto merge.
