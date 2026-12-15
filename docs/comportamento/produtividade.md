# Produtividade

Quanto cada setor produziu diante das horas das equipes dele: peças boas × minutos da etapa na versão da ficha que a OS seguiu, contra as horas do horário cadastrado em **Permissões › Equipes da unidade**. Código: `erp/productivity/src/main/kotlin/erp/productivity/**` e `erp/productivity-api`. Decisões no [ADR 0021](../adr/0021-produtividade-e-manutencao.md).

## Telas e ações

| Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova |
|---|---|---|---|---|

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET /api/units/{plant}/productivity` | Sem `@RequiresAction`: `Authorizer.scope(productivity.open)` nega quem não tem a Produtividade em nenhum setor (projeção) | Uma linha por setor no período (`from`, `until`, obrigatórios): boas, perdidas, minutos das equipes, parados, disponíveis e produzidos, a porcentagem e as peças sem tempo na ficha; os dias de trabalho sem nenhum apontamento na fábrica, que não contaram horas; e o dia corrente da fábrica. Quem alcança alguns setores só recebe as linhas, as horas e os dias deles | `ProductivityFlowTest#theTeamScheduleAndTheReportsGiveThePercentage()`; `ProductivityFlowTest#whoSeesOneSectorGetsOnlyItsRowAndItsDays()`; `TenantIsolationTest#aTokenOfOneClientReachesNoPlantOfTheOther()` |
| `GET …/productivity/machines` | Sem `@RequiresAction`: `Authorizer.scope(productivity.open)` (projeção) | As máquinas em uso nos setores que a pessoa alcança, por nome, com as preventivas da que vence antes à que vence depois; em cada máquina, se a pessoa registra manutenção (`canMaintain`) e altera o cadastro (`canEdit`); os setores em que ela cadastra máquinas; e o dia corrente da fábrica | `MachineMaintenanceFlowTest#whoHasOneSectorWorksOnlyInIt()`; `MachineMaintenanceFlowTest#whoOnlyConsultsChangesNothing()`; `TenantIsolationTest#aTokenOfOneClientReachesNoPlantOfTheOther()` |
| `PUT …/productivity/machines/{id}` | `productivity.machines` no setor da máquina e, na mudança, também no novo | Cadastra ou altera `name` e `sectorId`; o id é a chave de repetição | `MachineMaintenanceFlowTest#whoHasOneSectorWorksOnlyInIt()`; `MachineMaintenanceFlowTest#twoEqualNamesAtTheSameTimeLeaveOne()` |
| `DELETE …/productivity/machines/{id}` | `productivity.machines` no setor da máquina | Tira a máquina e as preventivas das listas; o histórico fica com os nomes. Repetir responde igual | `MachineMaintenanceFlowTest#theHistoryKeepsWhatWasDoneEvenAfterTheMachineLeaves()`; `MachineMaintenanceFlowTest#theExclusionAndTheMaintenanceDoNotCross()` |
| `PUT …/productivity/machines/{id}/preventives/{preventive}` | `productivity.machines` no setor da máquina | Cadastra ou altera `service`, `everyDays` e `lastDone`; o id da preventiva é a chave de repetição | `MachineMaintenanceFlowTest#repeatedNamesAndKeysAreRefused()`; `MachineMaintenanceFlowTest#twoEqualNamesAtTheSameTimeLeaveOne()` |
| `DELETE …/productivity/machines/{id}/preventives/{preventive}` | `productivity.machines` no setor da máquina | Tira a preventiva das listas. Repetir responde igual | `MachineMaintenanceFlowTest#theHistoryKeepsWhatWasDoneEvenAfterTheMachineLeaves()`; `MachineMaintenanceFlowTest#theExclusionAndTheMaintenanceDoNotCross()` |
| `GET …/productivity/maintenance` | Sem `@RequiresAction`: `Authorizer.scope(productivity.open)` (projeção) | As manutenções do período (`from`, `until`), da mais recente para a mais antiga, em páginas (`after`), com as estornadas marcadas e se a pessoa pode estornar cada uma (`canReverse`) | `MachineMaintenanceFlowTest#theHistoryIsPaged()`; `MachineMaintenanceFlowTest#theHistoryKeepsWhatWasDoneEvenAfterTheMachineLeaves()`; `TenantIsolationTest#aTokenOfOneClientReachesNoPlantOfTheOther()` |
| `PUT …/productivity/maintenance/{id}` | `productivity.maintain` no setor da máquina | Registra a manutenção: `machineId`, `preventiveId` (sem ela, um conserto), `day`, `stoppedMinutes` e `note`; o id é a chave de repetição | `MachineMaintenanceFlowTest#theMaintenanceMovesTheNextDateAndItsReversalBringsItBack()`; `MachineMaintenanceFlowTest#theSameMaintenanceIsRecordedAndReversedOnce()` |
| `PUT …/productivity/maintenance/{id}/reversal` | `productivity.maintain` no setor gravado na manutenção | Estorna: o tempo parada volta ao setor e a preventiva, à data anterior. Repetir responde igual, com uma auditoria só | `MachineMaintenanceFlowTest#theMaintenanceMovesTheNextDateAndItsReversalBringsItBack()`; `MachineMaintenanceFlowTest#theSameMaintenanceIsRecordedAndReversedOnce()` |

## Regras de negócio

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Produtividade = minutos produzidos ÷ minutos disponíveis; disponíveis são os das equipes do setor menos os de máquina parada. Acima de 100% fica como está | — | `WorkedPeriodTest#eachColumnComesFromItsSource()`; `WorkedPeriodTest#sixHoursOutOfEightAreSeventyFivePercent()`; `WorkedPeriodTest#overOneHundredStaysAsItIs()` |
| Minutos produzidos = peças boas (com o excedente) × minutos da etapa por peça na versão que a OS seguiu, mesmo a excluída da Engenharia (ADR 0020); no roteiro do produto, por kit; na OS de subproduto, por unidade. A peça perdida conta nas perdidas, sem produzir | — | `ProductOfPartsTest#eachStageHasTheMinutesOfWhatIsReportedInIt()`; `SubproductSheetTest#eachStageHasTheMinutesOfOneUnit()`; `ProductivityFlowTest#theOtherStagesCountTheirPiecesAndKits()`; `ProductivityFlowTest#anOrderOfARemovedVersionKeepsItsMinutes()`; `SubproductOrderFlowTest#theSubproductOrderCountsInProductivity()`; `WorkedPeriodTest#repeatingDecimalsLoseNothing()` |
| Etapa sem minutos na ficha: as peças boas dela contam nas boas e à parte (`untimed`), fora dos minutos produzidos | — | `WorkedPeriodTest#piecesWithoutTimeAreCountedApart()`; `PortContractTest#unknownVersionsHaveNoStageTimes()` |
| Setor sem horário em equipe nenhuma, ou sem hora disponível no período: sem porcentagem | — | `WorkedPeriodTest#aSectorWithoutScheduleHasNoPercent()`; `WorkedPeriodTest#noHoursLeftHasNoPercent()` |
| O dia em que ninguém apontou etapa nenhuma na fábrica (feriado, recesso) não conta horas nem paradas; se já passou e havia horário, vem em `discountedDays` | — | `WorkedPeriodTest#aDayWithoutReportsHasNoHours()`; `WorkedPeriodTest#onlyPastWorkDaysAreDiscounted()`; `ProductivityFlowTest#aLateReportBelongsToThePlantDay()` |
| As paradas de um dia não passam das horas do setor nesse dia | — | `WorkedPeriodTest#aStopIsCappedByTheHoursOfItsDay()` |
| O apontamento conta no dia do fuso da fábrica; o estornado não conta | — | `ProductivityFlowTest#aLateReportBelongsToThePlantDay()`; `ProductivityFlowTest#aReversedReportLeavesTheCount()`; `PortContractTest#aPlantWithoutReportsHasNoOutput()` |
| A etapa sem setor, ou de setor excluído, soma na linha sem setor, a última, sem porcentagem, só para quem vê a fábrica inteira | — | `WorkedPeriodTest#theSectorlessRowComesLastWithoutPercent()`; `WorkedPeriodTest#aStoppedSectorHasItsRowAndARemovedOneDoesNot()`; `ProductivityFlowTest#whoSeesOneSectorGetsOnlyItsRowAndItsDays()` |
| A máquina tem nome de até 160 caracteres, único no setor sem caixa nem acento, e um setor da fábrica | 400 "Informe o nome da máquina, com até 160 caracteres.", "Escolha o setor da máquina."; 409 "O setor já tem uma máquina com este nome." | `MachineryTest#theMachineHasANameAndASector()`; `MachineryTest#theNameIsUniqueInItsSector()`; `MachineMaintenanceFlowTest#repeatedNamesAndKeysAreRefused()` |
| A preventiva tem serviço de até 160 caracteres, único na máquina, e se repete de 1 a 3.650 dias desde a última vez | 400 "Informe o serviço da preventiva, com até 160 caracteres.", "O intervalo vai de 1 a 3.650 dias."; 409 "A máquina já tem uma preventiva deste serviço." | `MachineryTest#thePreventiveHasAServiceAnIntervalAndALastDate()`; `MachineryTest#theServiceIsUniqueInItsMachine()`; `MachineMaintenanceFlowTest#repeatedNamesAndKeysAreRefused()` |
| A próxima data conta da mais nova entre a última vez informada no cadastro e a última manutenção não estornada daquela preventiva; o conserto não conta | — | `MachineryTest#theNextDateFollowsTheLastOneDone()`; `MachineMaintenanceFlowTest#theMaintenanceMovesTheNextDateAndItsReversalBringsItBack()` |
| A manutenção tem de 0 a 1.440 minutos parada, dia até hoje e o que foi feito, com até 500 caracteres; a preventiva escolhida é uma das que a máquina tem | 400 "O tempo parada vai de 0 a 1.440 minutos.", "Conte o que foi feito, com até 500 caracteres."; 409 "Esta máquina não tem esta preventiva. Atualize a tela e escolha outra.", "Chave já utilizada para outra manutenção." | `MachineryTest#theMaintenanceHasADateTheStoppedTimeAndWhatWasDone()`; `MachineryTest#thePreventiveDoneIsOneOfTheMachine()`; `MachineryTest#theSameKeyOnlyRepeatsTheSameMaintenance()`; `MachineMaintenanceFlowTest#repeatedNamesAndKeysAreRefused()` |
| O tempo parada sai das horas do setor que a máquina tinha no registro, mesmo depois de ela mudar de setor; estornado, volta | — | `MachineMaintenanceFlowTest#theRecordStaysInTheSectorTheMachineHad()`; `ProductivityFlowTest#theStoppedMachineLeavesTheSectorHours()` |
| A máquina de setor excluído fica sem setor, só para quem vê a fábrica inteira, até alguém a mover | — | `MachineMaintenanceFlowTest#theRecordStaysInTheSectorTheMachineHad()`; `MachineryTest#theMachinesComeByNameWithTheMostLateFirst()` |
| Máquina e preventiva excluídas não voltam pela mesma chave nem recebem manutenção | 404 "Máquina não encontrada. Ela pode ter sido excluída.", "Preventiva não encontrada. Ela pode ter sido excluída." | `MachineMaintenanceFlowTest#theHistoryKeepsWhatWasDoneEvenAfterTheMachineLeaves()` |
| Período em ordem, entre 2000 e 2100 e de até 1 ano | 400 "A data inicial não pode ser posterior à data final.", "Informe um período entre 2000 e 2100.", "O período máximo é de 1 ano." | `ProductivityFlowTest#thePeriodHasOrderAndLimit()` |
| Consultar, registrar manutenção e cadastrar máquinas valem num setor | — | `PermissionRulesTest#onlySomePermissionsHoldInASector()`; `PermissionRulesTest#theCatalogTellsWhichModulesOpenBySector()` |

## Fatos publicados

- `MachineChanged`: máquina ou preventiva cadastrada, alterada ou excluída.
- `MaintenanceRecorded` e `MaintenanceReversed`: manutenção registrada e estornada.

## Dados

- `machine` e `machine_plan`: as máquinas e as preventivas; a excluída fica com `removed_at`.
- `machine_maintenance` e `machine_maintenance_reversal`: as manutenções, com o setor da máquina e quem registrou, e os estornos; só aceitam inclusão.
- Os apontamentos são da Produção, os minutos da Engenharia e os horários do Acesso.

## Integrações e configuração

- Pede à Produção `StageOutput` e à Engenharia `StageTimes` (portas em `erp/productivity-api`, implementadas por elas); lê do Acesso `SectorHours`, `PlantSectors` e `PlantDirectory`.
- O estorno grava `productivity.maintenance.reverse` no histórico de acessos, com a máquina, o dia e o tempo parada.
- Permissões usadas: `productivity.open`, `productivity.maintain` e `productivity.machines`.

## Lacunas

Nenhuma.
