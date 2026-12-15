# Produtividade

Quanto cada setor produziu diante das horas das equipes dele: peças boas × minutos da etapa na versão da ficha que a OS seguiu, contra as horas do horário cadastrado em **Permissões › Equipes da unidade**. Código: `erp/productivity/src/main/kotlin/erp/productivity/**` e `erp/productivity-api`. Decisões no [ADR 0021](../adr/0021-produtividade-e-manutencao.md).

## Telas e ações

| Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova |
|---|---|---|---|---|

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET /api/units/{plant}/productivity` | Sem `@RequiresAction`: `Authorizer.scope(productivity.open)` nega quem não tem a Produtividade em nenhum setor (projeção) | Uma linha por setor no período (`from`, `until`, obrigatórios): boas, perdidas, minutos das equipes, parados, disponíveis e produzidos, a porcentagem e as peças sem tempo na ficha; os dias de trabalho sem nenhum apontamento na fábrica, que não contaram horas; e o dia corrente da fábrica. Quem alcança alguns setores só recebe as linhas, as horas e os dias deles | `ProductivityFlowTest#theTeamScheduleAndTheReportsGiveThePercentage()`; `ProductivityFlowTest#whoSeesOneSectorGetsOnlyItsRowAndItsDays()`; `TenantIsolationTest#aTokenOfOneClientReachesNoPlantOfTheOther()` |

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
| Período em ordem, entre 2000 e 2100 e de até 1 ano | 400 "A data inicial não pode ser posterior à data final.", "Informe um período entre 2000 e 2100.", "O período máximo é de 1 ano." | `ProductivityFlowTest#thePeriodHasOrderAndLimit()` |
| Consultar, registrar manutenção e cadastrar máquinas valem num setor | — | `PermissionRulesTest#onlySomePermissionsHoldInASector()`; `PermissionRulesTest#theCatalogTellsWhichModulesOpenBySector()` |

## Fatos publicados

Nenhum.

## Dados

Nenhuma tabela própria: os apontamentos são da Produção, os minutos da Engenharia e os horários do Acesso.

## Integrações e configuração

- Pede à Produção `StageOutput` e à Engenharia `StageTimes` (portas em `erp/productivity-api`, implementadas por elas); lê do Acesso `SectorHours`, `PlantSectors` e `PlantDirectory`.
- Permissões usadas: `productivity.open`.

## Lacunas

Nenhuma.
