# Produtividade e manutenção: plano de implementação

> **Para quem executa:** usar superpowers:executing-plans, tarefa por tarefa, com os passos marcados.

**Objetivo:** mostrar a produtividade de cada setor com as horas das equipes e registrar a manutenção das máquinas.

**Arquitetura:** o horário mora em `platform/access`, com a equipe, e sai por uma porta de `access-api`. O contexto novo `erp/productivity` é dono das máquinas e manutenções e faz a conta; Produção entrega os apontamentos e Engenharia os minutos por portas de `productivity-api` (ADR 0002).

**Spec:** `docs/superpowers/specs/2026-12-15-produtividade-e-manutencao-design.md`. Prévias aprovadas ou mostradas: `1-equipes`, `2-editar-equipe`, `3-produtividade`.

## Restrições globais

- Branch `feat/produtividade` a partir da master com o PR da exclusão de versão mergeado; um PR.
- Migrações: `db/platform/V10__access_add_team_schedule.sql` e `db/erp/V35__productivity_machines.sql` (conferir o próximo número ao começar).
- Padrão 10/10 do AGENTS.md: regra só em `domain`, complexidade até 3 em `application`/`adapters`, arquivo até 250 linhas (back) e 200 (front), sem `!!`, sem calar lint, mutação ≥ 90%, rota de escrita com `@Races`, openapi + `npm run api:types` no mesmo commit.
- Minutos viajam como `Quantity`; horas na tela como "73 h 30"; porcentagem sem casa decimal.
- Dia é o da fábrica (`PlantDirectory.timeZone`). Período até 1 ano, com `BusinessDate.period`.

## Foco da revisão

1. Apontamento das 23h30: conta no dia da fábrica, não no dia UTC.
2. Equipe que troca de setor no meio do período: cada dia no setor daquele dia.
3. Duas manutenções no mesmo dia que somam mais que o turno: a parada para nas horas do dia.
4. Etapa cortada por placa (minutos por corte ÷ peças por corte): dízima somada sem perder minutos.
5. Pessoa que só vê um setor: não recebe a linha "Sem setor" nem os dias parados dos outros.

---

## Tarefa 1: horário da equipe no servidor

**Arquivos:** criar `platform/access/.../domain/Schedule.kt`, `adapters/persistence/JdbcSchedules.kt`, a migração V10; mudar `Administration.kt` (`TeamInput.schedule`, `AdminTeam.schedule`, `replays`, `teamChanges`), `TeamAdministrationService`, `Ports.kt`, `AccessPublishedPorts.kt`, `access-api` (porta `SectorHours`), `TableOwnershipTest`, `PortContractTest`, openapi. Testes: `ScheduleTest.kt` (unit), `TeamScheduleFlowTest.kt`, `CommandRacesTest`.

**Produz:**

```kotlin
data class Shift(val days: Set<DayOfWeek>, val start: LocalTime, val end: LocalTime, val breakMinutes: Int)   // minutes()
data class ScheduleInput(val since: LocalDate, val stations: Int, val shifts: List<Shift>)                     // validate(today)
data class TeamSchedule(val teamId: UUID, val sectorId: String, val since: LocalDate, val stations: Int, val shifts: List<Shift>)
fun sectorMinutes(schedules: List<TeamSchedule>, from: LocalDate, until: LocalDate): Map<String, Map<LocalDate, Long>>
interface SectorHours { fun minutes(plant: PlantId, from: LocalDate, until: LocalDate): Map<String, Map<LocalDate, Long>> } // access-api
```

- `TeamInput.schedule` nulo = bloco não mexido. Lista de horários vazia = tirar o horário.
- Vale desde D: apaga as vigências da equipe com início em D ou depois e grava a nova. Mudar de setor sem mexer no bloco grava a vigência de hoje com o setor novo; excluir a equipe grava uma vazia hoje.
- Tabela: `team_schedule(plant_id, team_id, since, sector_id, stations, shifts json)` com chave `(team_id, since)`, sem chave estrangeira: a equipe e o setor são apagados de verdade, e as horas do setor excluído saem na leitura. Os horários vão juntos num JSON porque são gravados e lidos sempre inteiros.

- [ ] `ScheduleTest`: `sevenToFiveWithNinetyMinutesOffIsEightAndAHalfHours`, `stationsMultiplyTheShift`, `aDayIsInOneRowOnly`, `exitComesAfterEntryAndTheBreakFits`, `sinceGoesUpToToday`, `eachDayUsesTheScheduleInForceInTheSectorOfThatDay`, `anEmptyScheduleEndsTheHours`. Recusas: "Um dia só pode estar em um horário", "A saída vem depois da entrada", "O intervalo tem de ser menor que o turno", "Informe de 1 a 999 postos", "O horário vale desde hoje ou antes".
- [ ] `TeamScheduleFlowTest`: grava com a equipe na mesma revisão; salvar sem o bloco mantém; data passada troca dali em diante; mudar de setor preserva o passado; excluir equipe preserva; excluir setor apaga; criação repetida só com o mesmo horário.
- [ ] Corrida: duas edições da mesma equipe com horários diferentes → uma ganha (200/409) e só o horário dela fica.
- [ ] Ver falhar, implementar, ver passar, commit.

## Tarefa 2: horário na tela da equipe

**Arquivos:** criar `frontend/packages/access/src/components/ScheduleFields.tsx`, `domain/schedule.ts`; mudar `TeamEditor.tsx`, `TeamDirectory.tsx`, `domain/administration.ts`. Testes: `domain-schedule.test.ts`, `team-schedule.test.tsx`.

- [ ] Bloco "Horário de trabalho" entre o setor e os integrantes, como na prévia 2: linhas Dias, Entrada, Saída, Intervalo (min); "Adicionar horário", "Remover"; "Postos ao mesmo tempo" com a explicação do laser; "Vale desde"; resumo "39 h por semana" ao digitar.
- [ ] O bloco só vai no pedido se foi mexido. Recusa local com a mesma frase do servidor, campo marcado e bolha do navegador calada (ADR 0019).
- [ ] Cartão da equipe: "42 h 30 por semana · 1 posto · seg a sex" ou "Sem horário cadastrado".
- [ ] Testes: o exemplo do cliente (7h às 17h, 90 min, seg a sex → 42 h 30), dia repetido, editar sem mexer não envia, cartão. Commit.

## Tarefa 3: contexto e conta da produtividade

**Arquivos:** módulos `erp/productivity-api` e `erp/productivity` (copiar `outsourcing`), `settings.gradle.kts`, `erp/app/build.gradle.kts`, `Permission.kt` + `PermissionCatalog.kt` + `UnitModule.PRODUCTIVITY`; `JdbcStageOutput.kt` em Produção; `PublishedStageTimes` em Engenharia. Testes: `ProductivityTest.kt`, `StageTimesTest.kt` (unit), `ProductivityFlowTest.kt`, `PortContractTest`, `TenantIsolationTest`.

**Produz (`productivity-api`):**

```kotlin
data class StageDone(val product: SheetVersion, val pieceIndex: Int, val stepIndex: Int, val stage: String, val sectorId: String?, val good: Long, val lost: Long)
interface StageOutput { fun done(plant: PlantId, from: LocalDate, until: LocalDate): List<StageDone>; fun activeDays(plant: PlantId, from: LocalDate, until: LocalDate): Set<LocalDate> }
data class StageKey(val product: SheetVersion, val pieceIndex: Int, val stepIndex: Int)
fun interface StageTimes { fun minutes(group: GroupId, versions: Set<SheetVersion>): Map<StageKey, Quantity> }   // por unidade apontada
```

**Domínio (`erp/productivity/domain/Productivity.kt`):**

```kotlin
data class SectorProductivity(val sectorId: String?, val good: Long, val lost: Long, val teamMinutes: Long, val stoppedMinutes: Long,
    val producedMinutes: Quantity, val percent: Int?, val untimed: Long, val scheduled: Boolean)
fun productivity(done: List<StageDone>, times: Map<StageKey, Quantity>, hours: Map<String, Map<LocalDate, Long>>,
    stops: List<Stop>, activeDays: Set<LocalDate>): List<SectorProductivity>
```

- A leitura da versão pelo número usa a tabela inteira (versão excluída continua contando, ADR 0020). Cobre ficha de produto com peça congelada, formato antigo (minutos por kit da linha ÷ peças por kit), roteiro do produto (por kit) e subproduto.
- Excedente concluído soma em `good`, o perdido em `lost`; estornado fica fora.
- Permissões: `productivity.open`, `productivity.maintain`, `productivity.machines`, as três valem por setor.
- Rota `GET /api/units/{plant}/productivity?from&until` → `{ rows, discountedDays, today }`, `@ScopedProjection`.

- [ ] Testes do domínio: cada coluna; `aStopIsCappedByTheHoursOfItsDay`; `aDayWithoutReportsHasNoHours`; `piecesWithoutTimeAreCountedApart`; `aSectorWithoutScheduleHasNoPercent`; `noHoursLeftHasNoPercent`; `overOneHundredStaysAsItIs`; `theSectorlessRowHasNoPercent`.
- [ ] Testes do fluxo: horário em Permissões → apontamento → 75%; estorno tira; OS de versão excluída conta; OS de subproduto; 23h30 no dia da fábrica; pessoa de um setor só vê a linha dele.
- [ ] Commit.

## Tarefa 4: máquinas e manutenção no servidor

**Arquivos:** `domain/Machine.kt`, `application/MachineService.kt`, `MaintenanceService.kt`, `adapters/persistence/JdbcMachines.kt`, `JdbcMaintenance.kt`, controllers, V35 (`machine`, `machine_plan`, `machine_maintenance`, `machine_maintenance_reversal`, só inclusão nas duas últimas), fatos `MachineChanged`, `MaintenanceRecorded`, `MaintenanceReversed`, auditoria `productivity.maintenance.reverse`.

**Rotas** (`/api/units/{plant}/productivity/…`): `GET machines`; `PUT machines/{id}`; `DELETE machines/{id}`; `PUT machines/{id}/plans/{plan}`; `DELETE machines/{id}/plans/{plan}`; `GET maintenance?from&until&offset`; `PUT maintenance/{id}`; `PUT maintenance/{id}/reversal`. O id do caminho é a chave de repetição.

- Próxima = última feita viva + intervalo; estornar devolve à anterior (ou à informada no cadastro). A manutenção guarda o setor da máquina na data.
- Recusas: nome repetido entre as ativas do setor; intervalo 1 a 3.650; parada 0 a 1.440; data futura; preventiva de outra máquina; estorno repetido é a mesma resposta.

- [ ] Testes unitários (`MaintenanceTest`), de fluxo (`MachineMaintenanceFlowTest`) e corrida de cada rota de escrita. Commit.

## Tarefa 5: tela Produtividade

**Arquivos:** pacote `frontend/packages/productivity` (`api.ts`, `domain/productivity.ts`, `components/ProductivityPage.tsx`, `SectorTable.tsx`, `Machines.tsx`, `RecordMaintenance.tsx`, `MachineForm.tsx`, `MaintenanceHistory.tsx`), menu em `@erp/app` depois de "Painel do turno". Reusa `usePagedRead` com `byDate`, `TableScroll`, `ConfirmDialog`, `displayInteger`, campos com recusa do padrão.

- [ ] Como a prévia 3: tabela por setor com os avisos na linha; manutenção com as vencidas primeiro; "Registrar manutenção"; "Cadastrar máquina ou preventiva"; "Manutenções do período" com "Estornar".
- [ ] Abre nos últimos 7 dias, até ontem. Com hoje no período, "Hoje ainda está em andamento". Dias descontados escritos por extenso.
- [ ] Estreita (390 px): lista rotulada, sem rolar a página para o lado.
- [ ] Testes de tela e um E2E: horário → apontamento → porcentagem → manutenção que desconta → estorno. Commit.

## Tarefa 6: documentos e verificação

- [ ] ADR 0021 (contexto novo, onde mora o horário, vigência), `docs/comportamento/produtividade.md`, `acesso.md`, glossário, `scripts/coverage.py` (`CONTEXTS`), retratos, inventário, mapa e grafo.
- [ ] Validação como usuário, revisão independente, mutação dos módulos tocados, `Fast`, `-Stage All -Base origin/master`, push e PR com auto merge.

## Perguntas ao cliente que não travam o começo

1. As pessoas divididas entre Montagem, Embalagem e Expedição ficam fixas num setor ou vão para onde há serviço? Padrão: fixas, com os postos divididos. A outra resposta acrescenta uma linha única aos setores que dividem pessoal (Tarefa 3).
2. Algum turno passa da meia-noite? Padrão: não, e a saída antes da entrada é recusada (Tarefa 1).
