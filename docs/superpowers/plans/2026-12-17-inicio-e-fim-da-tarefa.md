# Início e fim da tarefa no Kanban: plano de implementação

> **Para quem executa:** usar superpowers:executing-plans (ou superpowers:subagent-driven-development), tarefa por tarefa, com os passos marcados.

**Objetivo:** o operador marca o início de uma etapa no Kanban, o apontamento grava os minutos trabalhados (só no horário da equipe), o administrador corrige o tempo e a Produtividade por funcionário mostra o tempo medido e a eficiência.

**Arquitetura:** Acesso ganha a hora do intervalo no turno e publica os trechos de trabalho por setor (`SectorShifts`, porta de `access-api`). Produção guarda os inícios abertos (`production_stage_start`), calcula e grava os minutos no apontamento (lançamento só de inclusão) e registra a correção do administrador numa tabela própria, como o estorno. Produtividade soma os minutos gravados pela porta `StageOutput`.

**Tecnologias:** Kotlin/Spring (`platform/access`, `erp/production`, `erp/productivity`), MariaDB/Flyway, React/TypeScript (`@erp/access`, `@erp/production`, `@erp/productivity`, `@erp/shared`), OpenAPI.

**Spec:** `docs/superpowers/specs/2026-12-17-inicio-e-fim-da-tarefa-design.md`. Prévia aprovada pelo cliente: `output/previa-inicio-e-fim-da-tarefa/` (1 a 5). Onde a prévia mostra "sem início", vale a resposta do cliente: o tempo é informado.

## Restrições globais

- Branch `feat/inicio-e-fim-da-tarefa`, worktree `.claude/worktrees/inicio-e-fim-da-tarefa`, base `7084125b`. Um PR, um commit por tarefa.
- Migração `erp/app/src/main/resources/db/erp/V36__production_add_stage_time.sql` (próximo número; conferir ao começar). Ela roda com a API anterior no ar: colunas novas anuláveis ou com padrão.
- Padrão 10/10 do AGENTS.md: regra e recusa só em `domain` com `@Tag("unit")`; `@Transactional` só em `application`; complexidade até 3 fora do domínio; arquivo até 250 linhas (back) e 200 (front); nunca `!!`; nada cala lint; mutação ≥ 90% no domínio; toda rota de escrita com teste `@Tag("concurrency")` + `@Races`; openapi + `npm run api:types` no mesmo commit; teste de integração com injeção pelo construtor.
- Hora gravada em UTC (`LocalDateTime.now(clock)`); o corte usa o fuso da fábrica (`PlantDirectory.timeZone`).
- Minutos na tela por `displayHours` ("1 h 25", "45 min"); porcentagem inteira, como a do setor.
- Textos da tela (copiar exatos): "Iniciar etapa", "Em andamento desde 08:12", "Cancelar início", "Quanto tempo levou", "Tempo medido", "Tempo informado", "corrigido pelo administrador", "Corrigir tempo", "Eficiência", "Início do intervalo".
- Recusas (copiar exatas): "Informe quanto tempo levou"; "Informe um tempo de 1 min a 99 h 59"; "Não há peças para iniciar nesta etapa"; "Apontamento estornado não tem tempo a corrigir"; "Informe o início do intervalo"; "O intervalo fica dentro do turno".
- `WORKED_MINUTES_MAX = 5999` (99 h 59), no domínio da Produção.

## Foco da revisão

1. Iniciou às 16:10, turno 7h–17h com almoço 11h30–13h, apontou no dia seguinte às 9:15 → 3 h 05 (50 + 135 min), nunca 17 h 05. Tarefa 2.
2. Duas equipes do mesmo setor com turnos sobrepostos (6h–14h e 8h–17h): a sobreposição conta uma vez. Tarefa 2.
3. O apontamento repetido com a mesma chave depois que o início já foi consumido devolve o gravado, sem pedir o tempo de novo. Tarefa 5.
4. Duas pessoas iniciaram a mesma etapa e uma aponta: só o início dela fecha, e o cartão continua "Em andamento" com a outra. Tarefa 5.
5. Turno gravado antes, sem início do intervalo: o intervalo conta no meio do turno; turno sem intervalo não desconta nada. Tarefa 1.

---

## Tarefa 1: início do intervalo no turno e a porta `SectorShifts`

**Arquivos:** mudar `platform/access/.../domain/TeamSchedule.kt` (`Shift`, `sectorWindows`), `application/TeamSchedules.kt`, `AccessPublishedPorts.kt` se for ali o registro; `platform/access-api/.../PlantSectors.kt` (porta); `docs/openapi.json` (`TeamShift.breakStart`); `schema.d.ts`; `erp/app/src/test/resources/contract/domain-json.txt`; `frontend/packages/access/src/domain/schedule.ts`, `components/ScheduleFields.tsx`; `docs/comportamento/acesso.md:193-196`. Testes: `TeamScheduleTest.kt`, `TeamScheduleFlowTest.kt`, `PortContractTest.kt`, `team-schedule.test.tsx`, `domain-schedule.test.ts`.

**Produz:**

```kotlin
// access-api
/** Um trecho de trabalho num dia, na hora da fábrica. */
data class WorkWindow(val start: LocalTime, val end: LocalTime)
/** Os trechos das equipes do setor em cada dia, pelo horário que valia no dia; setor sem horário em dia nenhum: mapa vazio. */
fun interface SectorShifts { fun windows(plant: PlantId, sectorId: String, from: LocalDate, until: LocalDate): Map<LocalDate, List<WorkWindow>> }
// access domain
data class Shift(val days: Set<Int>, val start: LocalTime, val end: LocalTime, val breakMinutes: Int, val breakStart: LocalTime? = null)
fun Shift.windows(): List<WorkWindow>   // [start, breakStart) e [breakStart+break, end); sem breakStart, intervalo no meio do turno
fun sectorWindows(schedules: List<SectorSchedule>, sectorId: String, from: LocalDate, until: LocalDate): Map<LocalDate, List<WorkWindow>>
```

- `Shift.validate()`: com `breakMinutes > 0`, `breakStart` é obrigatório ("Informe o início do intervalo") e `start ≤ breakStart` e `breakStart + breakMinutes ≤ end` ("O intervalo fica dentro do turno"). Com intervalo zero, `breakStart` é ignorado. O JSON gravado antes, sem o campo, lê `null`.
- `Shift.text()` acrescenta o início do intervalo no fim só quando existe; o `scheduleHistory` do front aceita 4 ou 5 partes (o Histórico de acessos antigo continua legível).
- Tela: "Início do intervalo" (`type="time"`) ao lado de "Intervalo (min)"; a mesma frase de recusa no campo.

- [ ] `TeamScheduleTest`: `theBreakStartSplitsTheShiftInTwoWindows` (7h–17h, 11h30, 90 → 07:00–11:30 e 13:00–17:00); `aShiftSavedBeforeHasItsBreakInTheMiddle` (7h–17h, 90, sem início → 07:00–11:15 e 12:45–17:00); `aShiftWithoutBreakIsOneWindow`; `theBreakNeedsItsStartAndFitsTheShift` (as duas recusas); `sectorWindowsUseTheScheduleOfEachDayInThatSector` (folga sem trecho; outro setor fora).
- [ ] `TeamScheduleFlowTest`: o horário com `breakStart:"11:30:00"` volta igual no `GET`; sem o campo, com intervalo, é 400 "Informe o início do intervalo".
- [ ] `PortContractTest`: `aSectorWithoutScheduleHasNoWindows` → `emptyMap()`.
- [ ] Front: `team-schedule.test.tsx` "das 7h às 17h com intervalo das 11h30: envia breakStart" e a recusa local; `domain-schedule.test.ts` lê o histórico com 4 e com 5 partes.
- [ ] Ver falhar, implementar, ver passar (`./gradlew :platform:access:test`, `:erp:app:test --tests '*TeamSchedule*' --tests '*PortContract*'`, `npx vitest run tests/team-schedule.test.tsx tests/domain-schedule.test.ts`). Commit.

## Tarefa 2: regra do tempo trabalhado (domínio da Produção)

**Arquivos:** criar `erp/production/src/main/kotlin/erp/production/domain/WorkedTime.kt`. Teste: `erp/production/src/test/kotlin/erp/WorkedTimeTest.kt` (`@Tag("unit")`).

**Produz:**

```kotlin
const val WORKED_MINUTES_MAX = 5999
/** O tempo de um apontamento: [startedAt] (UTC) só pelo relógio; [typed] quando a pessoa informou. */
data class Worked(val startedAt: LocalDateTime?, val minutes: Long, val typed: Boolean)
object WorkedTime {
    /** Minutos de [from] a [to] (hora da fábrica) dentro dos trechos de cada dia; trechos sobrepostos contam uma vez; sem trecho em dia nenhum ([windows] vazio), o relógio inteiro. */
    fun clipped(from: LocalDateTime, to: LocalDateTime, windows: Map<LocalDate, List<WorkWindow>>): Long
    /** Com início aberto, o relógio cortado ([typed] é ignorado); sem ele, o tempo informado, obrigatório, de 1 a [WORKED_MINUTES_MAX]. */
    fun of(startedAt: LocalDateTime?, typed: Int?, at: LocalDateTime, zone: ZoneId, windows: Map<LocalDate, List<WorkWindow>>): Worked
    /** A correção do administrador: de 1 a [WORKED_MINUTES_MAX]. */
    fun corrected(minutes: Int): Long
}
```

- [ ] Testes: `theNightAndTheLunchAreOutOfTheClock` (Foco 1: 16:10 → 09:15 do dia seguinte = 185); `overlappingTeamsCountOnce` (Foco 2: 6h–14h e 8h–17h, das 7h às 15h = 480); `aDayOffCountsNothing`; `aSectorWithoutScheduleCountsTheWholeClock`; `aStartAndAReportInsideTheLunchAreZero`; `theFactoryDayIsUsedNotTheUtcDay` (23h30 em São Paulo); `withoutAStartTheTypedTimeIsRequired` ("Informe quanto tempo levou"); `theTypedTimeGoesFromOneMinuteTo99h59` ("Informe um tempo de 1 min a 99 h 59" para 0 e 6000); `withAStartTheTypedTimeIsIgnored`; `theCorrectionHasTheSameLimits`.
- [ ] Ver falhar, implementar, ver passar (`./gradlew :erp:production:test --tests '*WorkedTime*'`). Commit.

## Tarefa 3: migração, tabelas e repositórios

**Arquivos:** criar `V36__production_add_stage_time.sql` e `adapters/persistence/JdbcStageStarts.kt`; mudar `JdbcStageReports.kt` (`insert`, `report()`, `recent`, `correct`), `application/Ports.kt` (`StageReports`, `StageReportEntry`, porta `StageStarts`), `ProductionApi.kt` (`StageReport`); `TableOwnershipTest.kt` (owners + `bounded`/`grows`), `AuditTrailTest.kt` (`LEDGERS`).

**Migração:**
- `production_stage_start(plant_id, order_id uuid, id uuid, piece_index, step_index, actor_name longtext, actor_issuer varchar(255), actor_subject varchar(255), started_at datetime(6))`, chave `(plant_id, order_id, id)`, única `(plant_id, order_id, piece_index, step_index, actor_issuer, actor_subject)`, FK para `production_order`. Não é lançamento: o início some ao apontar ou cancelar. `bounded`.
- `production_stage_report` + `started_at datetime(6) null`, `worked_minutes int null` (check `>= 0`), `worked_typed boolean not null default false`.
- `production_report_worked_fix(sequence_id, plant_id, order_id, request_id, report_id, minutes, actor_name, actor_issuer, actor_subject, occurred_at)`, única `(plant_id, order_id, request_id)`, chave `(plant_id, order_id, report_id, sequence_id)`, FK para a OS, gatilhos `append_only` de update e delete como na V3. `grows`, e entra em `LEDGERS`.
- Recriar `stage_report_author` (V20:14-18) com as colunas novas e `fixed_minutes` = minutos da correção mais recente do apontamento (nulo sem correção).

**Produz:**

```kotlin
data class StageStart(val id: UUID, val pieceIndex: Int, val stepIndex: Int, val actor: Actor, val name: String, val since: LocalDateTime)
interface StageStarts {
    fun open(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<StageStart>>          // IN_CHUNK
    fun insert(access: PlantAccess, order: UUID, id: UUID, pieceIndex: Int, stepIndex: Int, at: LocalDateTime): Boolean // false: a pessoa já tem início aberto na etapa
    fun remove(plant: PlantId, order: UUID, id: UUID): Boolean
}
// StageReports.insert(access, order, request, command, materials, at, worked: Worked)
// StageReports.correct(access: PlantAccess, order: UUID, request: UUID, report: UUID, minutes: Long, at: LocalDateTime): Boolean // false: chave repetida
// StageReport (api) + startedAt: Instant?, workedMinutes: Long?, workedTyped: Boolean, workedFixed: Boolean  (minutos = fixed_minutes ?: worked_minutes)
// StageReportEntry + requestId: UUID e os mesmos quatro campos
```

- [ ] Integração (`ProductionOrderTest`, novo caso `theStageTimeColumnsAcceptTheApiBefore`): um insert com as colunas da V35 (como `:304`) continua válido e lê `workedMinutes` nulo; `update` em `production_report_worked_fix` falha com "Lançamento só aceita inclusão".
- [ ] `TableOwnershipTest` e `AuditTrailTest` verdes com as duas tabelas. Commit.

## Tarefa 4: iniciar e cancelar a etapa, e o início no Kanban

**Arquivos:** criar `application/StageStartService.kt` e `domain/StageStarts.kt`; mudar `ExecutionService` (`board(plant, me)`, `detail(plant, id, me)` com os inícios), `ProductionVisibility` (`start`, `cancel`), `StageProjection` (nomes só com `BOARD_PEOPLE`), `ProductionControllers.kt` (`ExecutionController`), `ProductionApi.kt` (`StageProgress.starts`, fatos), `docs/openapi.json`, `schema.d.ts`, `docs/comportamento/producao.md`. Testes: `StageStartsTest.kt` (unit), `ProductionOrderTest`, `CommandRacesTest`.

**Rotas** (com `@ScopedProjection`, setor da etapa e `BOARD_REPORT`, como o apontamento em `ProductionVisibility.report:102-114`):
- `PUT /api/units/{plant}/production-orders/{id}/stage-starts/{requestId}` corpo `{pieceIndex, stepIndex}` → `Execution` (`view=board`).
- `DELETE /api/units/{plant}/production-orders/{id}/stage-starts/{requestId}` → `Execution`. Só a própria conta apaga o próprio início; início que não existe (repetição) devolve a execução sem erro.

**Produz:**

```kotlin
/** Um início aberto como a tela o vê: [person] só com board.data.people; [id] só no da própria conta. */
data class StageStartView(val since: Instant, val mine: Boolean, @get:JsonInclude(NON_NULL) val id: UUID?, @get:JsonInclude(NON_NULL) val person: String?)
// StageProgress + starts: List<StageStartView> (NON_EMPTY)
data class StageStarted(override val plant: PlantId, val orderId: UUID, val pieceIndex: Int, val stepIndex: Int) : PlantEvent
data class StageStartCancelled(override val plant: PlantId, val orderId: UUID, val startId: UUID) : PlantEvent
object StageStartRules {
    /** A etapa aceita início quando aceitaria apontamento: tem peças ou excedente. */
    fun acceptsStart(progress: Execution, pieceIndex: Int, stepIndex: Int)   // recusa "Não há peças para iniciar nesta etapa"
    fun Execution.withStarts(starts: List<StageStart>, me: Actor): Execution
}
```

- Iniciar trava a OS (`repository.required(lock = true)`), confere a regra, grava; a pessoa que já tem início aberto na etapa mantém o primeiro, sem fato novo. A chave repetida não grava nem publica.
- [ ] Unit: `aStageWithoutPiecesCannotStart`; `eachPersonHasOneStartPerStage`; `theCardShowsTheOldestStartAndTheNames`; `withoutPeopleTheNamesAreHidden`.
- [ ] Integração: iniciar → `GET kanban` traz `starts[0].since` e o nome; operador sem `board.data.people` não vê o nome; fora do setor é 403; cancelar o próprio some do Kanban; cancelar o de outra conta não apaga; fatos `StageStarted`/`StageStartCancelled` só na gravação.
- [ ] Corrida (`CommandRacesTest`): `@Races("PUT /api/units/{plant}/production-orders/{id}/stage-starts/{requestId}")` `twoStartsOfTheSamePersonKeepOne`; `@Races` do `DELETE` com o `PUT .../reports/{requestId}`: `aCancelRacingTheReportNeverLosesTheTime` (no fim, o início sumiu e o apontamento tem tempo).
- [ ] Ver falhar, implementar, ver passar. Commit.

## Tarefa 5: o apontamento grava o tempo

**Arquivos:** mudar `ExecutionService.report`, `domain/Routing.kt` (`StageCommand.typedMinutes: Int?`), `ReportInputs.kt` (`minutes`), `docs/openapi.json` (`ReportStageInput.minutes`), `schema.d.ts`. Testes: `ProductionOrderTest`, `RoutingRulesTest`.

- Depois de `RoutingProgress.accepts`: lê e apaga o início da conta naquela etapa (sob a trava da OS), busca `SectorShifts.windows` do setor da etapa entre o dia do início e hoje (só com início), chama `WorkedTime.of` e grava com `reports.insert(..., worked)`. O setor da etapa é o do roteiro da OS; sem setor, mapa vazio.
- [ ] Integração: com início às 08:12 e apontamento às 09:37 → `workedMinutes=85`, `startedAt` gravado, início fechado (Kanban sem `starts`); sem início e sem `minutes` → 400 "Informe quanto tempo levou"; sem início com `minutes=90` → `workedTyped=true`; duas pessoas iniciaram, uma aponta → a outra continua em `starts` (Foco 4); a mesma chave repetida depois do início consumido → 200 com o gravado (Foco 3); apontamento parcial fecha o início, e o próximo pede início ou tempo.
- [ ] Atualizar os testes que apontam sem tempo (`ProductionOrderTest`, `ExcessStockFlowTest`, `CommandRacesTest`, e2e) para mandar `minutes` ou iniciar antes; os inserts diretos no banco não mudam.
- [ ] Ver falhar, implementar, ver passar. Commit.

## Tarefa 6: correção do tempo pelo administrador

**Arquivos:** criar `application/WorkedCorrections.kt`; mudar `domain/Routing.kt` ou `StageStarts.kt` (`acceptsCorrection`), `ProductionControllers.kt`, `platform/access-api/.../Authorization.kt` (`AuditedOperation.STAGE_REPORT_WORKED_CORRECTION("production.report.worked")`), `frontend/packages/access/src/domain/actionLabels.ts` e `history.ts` (rótulo "Correção do tempo do apontamento"), `ProductionApi.kt` (fato), `docs/openapi.json`, `schema.d.ts`. Testes: `ProductionOrderTest`, `CommandRacesTest`, `StageStartsTest`.

- `PUT /api/units/{plant}/production-orders/{id}/worked-corrections/{requestId}` corpo `{reportId, minutes}` → 204. `@RequiresAction(Permission.ADMIN_OPEN)`, como o histórico (`ProductionControllers.kt:188-191`).
- Trava a OS; chave repetida não grava, não audita, não publica; apontamento estornado recusa "Apontamento estornado não tem tempo a corrigir"; grava a correção; audita "Tempo do apontamento de {quantidade} em {etapa} na OS {número}: de {antigo} para {novo} min" (`"sem tempo"` quando não havia); publica `StageWorkedCorrected(plant, orderId, reportId)`.
- [ ] Integração: a correção muda `workedMinutes` e marca `workedFixed` no histórico e no `GET execution`; operador é 403; estornado é 409; a auditoria tem o texto; a repetição não audita.
- [ ] Corrida: `@Races("PUT .../worked-corrections/{requestId}")` `twoCorrectionsOfTheSameReportKeepTheLast`.
- [ ] Ver falhar, implementar, ver passar. Commit.

## Tarefa 7: tempo medido e eficiência na Produtividade

**Arquivos:** `erp/productivity-api/.../ProductivityApi.kt` (`StageDone.worked: Long?`, `StageDone.typed`, `PersonReport.startedAt/workedMinutes/typed/fixed`); `erp/production/.../PeriodOutput.kt` e `JdbcStageOutput.kt` (lê minutos efetivos de `stage_report_author`); `erp/productivity/.../domain/WorkedPeople.kt` (`PersonOutput`); `WorkedPeriod.kt` (`percentOf` reaproveitado); `docs/openapi.json`; `domain-json.txt`; `docs/comportamento/produtividade.md`. Testes: `WorkedPeopleTest`, `PeopleProductivityFlowTest`, `PortContractTest`.

**Produz:** `PersonOutput` + `measuredMinutes: Long`, `efficiency: Long?`, `typed: Int` (apontamentos com tempo informado), `unmeasured: Int` (apontamentos sem tempo, os antigos).

- Eficiência = Σ (boas × minutos da ficha) ÷ Σ minutos medidos × 100, só nos apontamentos com tempo e com minutos na ficha; nula sem minutos medidos.
- [ ] `WorkedPeopleTest`: o exemplo da prévia (Elisa: 405 boas a 2,5 min em 1.160 min medidos → 87%, `typed`/`unmeasured` contados); `aReportOnlyOfLossesCountsItsTime`; `aStageWithoutTimeInTheSheetStaysOutOfTheEfficiency`; `noMeasuredTimeHasNoEfficiency`.
- [ ] `PeopleProductivityFlowTest`: inserts com `worked_minutes`; correção vale na soma; a lista da pessoa traz `startedAt`, `workedMinutes`, `typed`, `fixed`.
- [ ] Ver falhar, implementar, ver passar. Commit.

## Tarefa 8: tela da etapa e cartão do Kanban

**Arquivos:** criar `frontend/packages/production/src/domain/starts.ts`, `components/StageClock.tsx`, `components/TypedTime.tsx`; mudar `domain/execution.ts` (tipos), `domain/intents.ts` (`parseReport` mantém `minutes`), `api.ts` (`startStage`, `cancelStart`), `Board.tsx` (`WorkCard`), `StageWork.tsx` (encaixe do `StageClock` antes do `ReportArea`), `ReportArea.tsx`/`ReportForm.tsx` (prop `started`), `StageHistory.tsx`, `kanban.css`; `frontend/packages/shared/src/format/dates.ts` (`formatTime(instant, timeZone)` → "08:12"). Testes: `kanban.test.tsx`, `frontend/e2e/production.spec.ts`.

- Igual às prévias 1 a 4. Cartão: `span.card-running` "Em andamento desde 08:12" com os nomes em `small`. Etapa sem início da própria conta: "Iniciar etapa" (`order-action`) e a frase "Clique em Iniciar etapa quando começar. Sem iniciar, informe no apontamento quanto tempo levou." Com início: "Em andamento desde 08:12 · 1 h 25 até agora" (início de outro dia: "desde 16/12, 16:10"), o nome e "Cancelar início". Depois do apontamento confirmado: "Apontamento registrado. Tempo medido: 1 h 25."
- `TypedTime`: "Quanto tempo levou", campos `h` (0–99) e `min` (0–59), só quando a conta não iniciou; vazio recusa no campo com "Informe quanto tempo levou" sem ir ao servidor.
- Histórico da etapa: "Tempo medido: 1 h 25 · das 08:12 às 09:37", "Tempo informado: 1 h 30", e " · corrigido pelo administrador".
- [ ] `kanban.test.tsx`: iniciar mostra o bloco e o cartão; cancelar volta o botão; apontar sem iniciar exige o tempo e envia `minutes`; o pendente guardado reenvia o mesmo `minutes`; o histórico mostra as três formas; sem `board.data.people` o cartão não tem nome.
- [ ] e2e `production.spec.ts`: na jornada principal, "Iniciar etapa" antes de apontar e "Tempo medido" no histórico; 390 px sem rolagem horizontal.
- [ ] Ver falhar, implementar, ver passar (`npx vitest run tests/kanban.test.tsx`). Commit.

## Tarefa 9: correção no Histórico de apontamentos

**Arquivos:** criar `components/WorkedCorrection.tsx`; mudar `ReportHistory.tsx` (coluna "Tempo", `key` pelo `requestId`), `api.ts` (`correctWorked`). Teste: `kanban.test.tsx`.

- Coluna "Tempo": `displayHours` + " · informado" / " · corrigido", ou "—". "Corrigir tempo" abre `h`/`min` com "Salvar" e "Cancelar"; ao salvar, relê o histórico; a recusa do servidor aparece na linha.
- [ ] Testes: o administrador corrige e a linha mostra o novo tempo "· corrigido"; a recusa aparece na linha; quem não administra não vê o histórico (teste existente).
- [ ] Commit.

## Tarefa 10: colunas novas na Produtividade

**Arquivos:** `frontend/packages/productivity/src/domain/people.ts`, `domain/productivity.ts` (avisos), `components/PeopleSection.tsx`, `components/PersonReports.tsx`. Testes: `productivity-people.test.tsx`, `domain-people.test.ts`.

- Igual à prévia 5: colunas "Tempo medido" e "Eficiência" depois de "Tempo produzido"; avisos sob o nome "N tempos informados" e "N apontamentos sem tempo medido"; frase abaixo da tabela: "Tempo medido: do Iniciar ao apontamento, só no horário da equipe (sem noite e sem almoço). Eficiência: tempo da ficha ÷ tempo medido, só nos apontamentos com tempo medido." Lista da pessoa: "Início" e "Tempo medido" ("3 h 05 · informado", "—" sem tempo).
- [ ] Atualizar as células esperadas (`productivity-people.test.tsx:102-109`, `toHaveLength`) e os testes de domínio. Commit.

## Tarefa 11: documentação e retratos

**Arquivos:** `docs/adr/0025-inicio-e-fim-da-tarefa.md` (revê a alternativa "cronômetro" da 0021), `docs/adr/README.md`, `docs/glossario.md` (Início da etapa, Tempo medido, Tempo informado, Correção do tempo, Eficiência, Início do intervalo), `docs/comportamento/producao.md`, `telas-producao.md`, `produtividade.md`, `acesso.md`; retratos e grafo.

- [ ] `python scripts/behavior_map.py` sem lacuna; `./scripts/verify.ps1 -Stage Portraits -Update` e revisar a diferença; `graphify update .`. Commit.

## Tarefa 12: validação como usuário, CI local e PR

- [ ] Subir a pilha local da branch e um agente valida como usuário, com `progresso.md` e prints em `output/validacao-inicio-e-fim-da-tarefa/`: as cinco telas da prévia, o Foco da revisão 1 a 5 e a correção. O briefing lista as decisões tomadas (não são achados): duas casas, ponto nunca é milhar, tempo vale cheio nas tarefas simultâneas.
- [ ] Achados entram neste PR. Depois: `verify.ps1 -Stage Fast` e `-Stage All -Base origin/master` (E2E/Operations pelo Terminal, com `.done`).
- [ ] Push (um por vez), PR com o template e auto merge (merge commit). O deploy espera a aprovação do usuário.
