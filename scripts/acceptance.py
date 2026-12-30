"""Reconcilia cenários de aceite com resultados JUnit produzidos nesta execução."""
from pathlib import Path
from xml.etree import ElementTree as ET
import json
from modules import ROOT, junit_reports

JOURNEYS = "reports/journeys.xml"
UI = "reports/ui.xml"
# Os XML do Gradle vêm de todos os módulos (junit_reports); o padrão filtra pelo nome do arquivo.
JUNIT = "TEST-*.xml"

suites = {
    "ciclo-de-acesso": (JOURNEYS, [
        "a sessão da conta nova acompanha concessão, retirada do preço e revogação do Kanban",
        "a sessão da conta existente acompanha concessão, retirada do preço e revogação do Kanban",
        "um administrador cadastra outro administrador, que entra, e revoga seu perfil"]),
    "gabarito-excel-api": ("TEST-erp.Workbook*Test.xml", [
        "comparesReleasedRequirementsAndKanbanVolumesWithTheSelectedOrder()",
        "sourceOrderReconcilesRequirementsAndAllTwelveRouteCards()",
        "suppliedPurchaseMatchesStockAndZeroBinsDistinguishTheApprovedAlertRule()",
        "materializedCapacityMatchesTheFiveZeroBinsInTheSource()",
        "completingFiveSourceCardsMatchesTheRecalculatedBottleneckUntilASeparation()",
        "purchaseSummaryFilterAndWeightedCostMatchThePurchasedMaterial()",
        "lastSaleRowHasAValueAndEntersManagementOnDispatch()",
        "partialExternalServiceHasAValueWhileTheContractAwaitsCompletion()",
        "costOfIntermediateAndChannelPricesUseAllPricedMaterials()",
        "laborUsesTheElevenLaserTimesOfTheUnassembledVariant()"]),
    "gabarito-excel-interface": (UI, [
        "confere necessidade, rendimento, cortes, minutos por kit e carga das onze linhas de laser com o Excel",
        "confere lote, quantidades e roteiro impresso contra as doze linhas da ordem selecionada no Excel"]),
    "painel-geral": (JUNIT, [
        "factoryCalendarIncludesLocalMidnightAndPreservesExplicitLegacyOffset()",
        "currentDashboardExplainsStagesAndFortnightSuggestions()",
        "fortnightCascadesTheSalesTrendIntoTheSheets()",
        "stageTotalsPreserveEveryPieceAtTheCeilings()",
        "separationMovesSharedCapacityAndReceiptConsumesItOnce(ApplicationEvents)",
        "managementRecognizesShipmentAndCommercialAdjustmentOnTheirOwnDates()",
        "kitServiceReleasesFullContractOnlyAfterTheLastDelivery()",
        "managementTotalsAndRowsRequireBothCurrentPlantGrants()",
        "changesWakeOnlyTheFactoryAfterCommittedWrites()",
        "simultaneousFinalDeliveriesAndDispatchCancellationUseEachBalanceOnce()"]),
    "painel-interface": (UI, [
        "a resposta negada da fábrica anterior preserva o painel e os valores da fábrica selecionada",
        "o painel usa o dia da fábrica e descarta valores e movimentos de um período anterior",
        "uma atualização do material substitui o vencimento anterior e cancela a consulta ao sair do painel",
        "trocar a fábrica ou revogar Gestão em sessão aberta retira os valores exibidos",
        "a quinzena relê sozinha na meia-noite da fábrica, sem aguardar outra movimentação"]),
    "painel-no-posto": (JOURNEYS, [
        "58 placas aprovadas abastecem outra OS e recebem custo final de cinco reais",
        "a reserva e a entrada em outro posto atualizam os materiais no painel aberto",
        "o painel abre o extrato das 20 placas livres e o Kanban das quatro peças disponíveis",
        "a Gestão abre os lançamentos da expedição e do estorno que somam R$ 320",
        "painel abre a ficha de montagem, simula um kit e confirma a separação pela OS"]),
    "regressao-estoque": (JUNIT, [
        "materialUsesFollowTheWindowBoundsAtTheEvaluationInstant()",
        "generatedStockCommandsReconcileAfterEveryCommitAndReplay()",
        "checksPartialInternalProductionAndReconcilesTheConsumedPlatesAtClosure()"]),
    "contratos-de-resposta": (JUNIT, [
        "stockSuccessAndValidationErrorMatchResponseSchemas()",
        "dashboardResponsesRespectSchemasRolesAndPlantScope()"]),
    "terceiros": (JOURNEYS, ["lote de 100 kits mantém cinco a entregar e libera R$ 200 uma única vez"]),
    "operacao": ("reports/operations.xml", [
        "turno simultâneo reconcilia apontamentos e leituras do Kanban",
        "restaura a OS parcial em MariaDB vazio e retoma o consumo sem duplicação"]),
    "paridade-planilha": (JUNIT, [
        "quotesFrozenVersionsUsingEffectiveWeightedPurchases()",
        "filtersPurchasesAndCalculatesReplenishmentFromActualMovements()",
        "replenishmentCountsActualConsumptionInTheSelectedInterval()",
        "returnedIntermediateCreditsSixExactlyOnceAndLossCreditsNothing()",
        "materialPrecisionMatchesStock()", "theVillageInTheOldFormatKeepsItsMinutes()",
        "costsUsePublishedTimesAndRoundAfterSumming()"]),
    "atualizacao-recente": ("reports/upgrade-recent.xml", [
        "migratesTheRecentInstallationToTheCurrentSchema()", "keepsEveryRecordOfTheRecentInstallation()",
        "readsEveryPlantAfterTheUpgrade()", "theStoredBalanceMatchesTheLedgerAfterTheUpgrade()"]),
    "integracao": (JUNIT, [
        "closingDuringConsumptionReleasesOnlyTheUnspentReservation()",
        "mixedKitLotsAndLocalReceiptsConsumeSeparatedPartsOnce()",
        "returnsStayWithinEachDispatchAndOnlyGoodKitsCanBeSoldAgain()",
        "inspectionAndCommercialAdjustmentEnforceIndependentPlantGrants()",
        "saleReducesOnlyFinishedStockAndReplayIsSafe(ApplicationEvents)", "finishedInventoryAndCompetingSalesNeverOverdraw()",
        "repeatedRecountsUseTheEffectiveRevisionAndPreserveHistory()", "reconcilesShortageAndClosesUnusedReservation()",
        "purchasesRemainLinkedToPhysicalReceiptsAndReversals(ApplicationEvents)", "returnsToSupplierLedgerLeaveFortyPiecesOutstanding(ApplicationEvents)",
        "capacityUsesFreePartsAndIgnoresReplayedAssembly()", "costsApplyEachStageRateAndChannelPercentages()",
        "shiftDashboardTracesReceivedKitsToTheirOrder()", "plantGrantsCanBeChangedWithoutReplacingTheSession()",
        "scopedRoles()", "sectorAndSuspension()", "preservesPublishedVersions()", "rejectsInvalidCatalogsAndDrafts()",
        "concurrentRetryAndImmutableHistory()", "publicationsOfTheSameGroupNeverRunTogether()",
        "duplicateGrantsAreRejectedAtEveryScope()", "oidcIdentityUsesExactStringComparison()",
        "auditPreservesUtcMicrosecondsAfter2038()", "httpErrorsAndReadiness()", "contextsSeeEachOtherOnlyThroughTheirApi()",
        "contextsHaveNoCycles()", "layersPointInward()", "transactionsBelongToUseCases()", "sqlStaysInPersistenceAdapters()", "httpStaysInWebAdapters()",
        "opensOneHundredPlatesOnce()", "reconcilesReceiptsAndLinkedReversals()", "checksPrecisionUnitAndHistoricalCatalog()",
        "isolatesPlantsAndLimitsStockGrants()", "serializesCompetingFirstMovements()",
        "protectsPhysicalStockAlreadyReservedForOrders()", "rejectsIncompatibleReservationsWithoutHoldingMaterial()",
        "serializesReservationAndReversalOfTheSameStock()", "releasesOneHundredKitsReservingThirtyOfOneHundredPlates()",
        "preservesSheetAndReplaysCreationAndRelease()", "insufficientSecondMaterialRollsBackReleaseAndAllReservations()",
        "concurrentOrdersAndRetriesPreserveAvailableStock()", "limitsOrdersToFactoryAndRequiresSeparateGrants()",
        "rejectsUnpublishedSheetsAndNonIntegralKitCounts()", "cuttingTheVillageConsumesTwelveWhitePlatesOnce()", "checkingThirtyVillageKitsReceivesThemOnceAndKeepsOrderOpen()",
        "reportsOnlyAvailablePiecesInTheirPublishedRoute()", "rejectsInvalidConsumptionAndScopesStageReporting()",
        "competingStageReportsCannotOverdrawOrDuplicate()",
        "consumesOnlyTheReservationOfTheReportingOrder()", "competingConsumptionCannotOverdrawTheOrderReservation()"]),
    "contrato": (JUNIT, ["openApiMatchesHandlers()", "stockReadsRequestedVersion()"]),
    "interface": (UI, ["arredonda cada peça para ciclos inteiros antes de somar os minutos",
        "recalcula ciclos inteiros por peça nos limites do ciclo",
        "registra uma venda e consulta o total no histórico", "planejamento mostra o gargalo e simula reposição",
        "administrador e responsável do estoque lançam peças; quem só consulta não lança",
        "custos exigem taxas por etapa e identificam material sem compra", "correção identifica a conferência por data, conferente e quantidade e envia revisão e justificativa",
        "prévia de materiais por linha", "abre e corrige o arquivo de prévia", "UI-A1 carregamento, equipe, lista vazia, erro e saída",
        "seleção de unidade, setores e revogação", "entrada indisponível e conta suspensa",
        "UI-E2 cadastros, rascunho e histórico consultável", "inicialização OIDC, renovação e saída", "login indisponível",
        "UI-EST abrir 100 placas atualiza os saldos e o extrato do material",
        "UI-OS conferir 30 kits e retomar a entrada após perder a resposta",
        "UI-OS criar e liberar a ordem de 100 kits confirma a reserva de 30 placas",
        "UI-KAN corte da Casinha Branca consome 12 placas e libera peças para limpeza",
        "consumo no corte mostra a baixa e protege o vínculo com a OS"]),
    "e2e": ("reports/*.xml", ["troca de operador no mesmo posto", "setor e suspensão com o mesmo token", "funcionário sem concessão","regional escolhe e retoma a unidade",
        "publica V1 e V2 pelas fichas das peças e preserva a composição e o roteiro de cada versão", "histórico após reiniciar a API",
        "inventário inicial preserva 100 placas após perder a resposta e reenviar",
        "liberar a Vila Natalina reserva 30 de 100 placas brancas e mantém 70 disponíveis",
        "conferir 30 kits da Vila dá entrada parcial e mantém a OS aberta",
        "o corte de 60 casinhas consome 12 placas uma única vez e libera a limpeza"]),
}


def files(root, pattern):
    if pattern.startswith("TEST-"):
        return [path for path in junit_reports(root) if path.match(pattern)]
    return sorted(root.glob(pattern))


def reconcile(root=ROOT):
    report = {}
    for suite, (pattern, expected) in suites.items():
        passed = {case.attrib["name"] for path in files(root, pattern)
                  for case in ET.parse(path).iter("testcase")
                  if all(case.find(tag) is None for tag in ("failure", "error", "skipped"))}
        missing = sorted(set(expected) - passed)
        report[suite] = {"passed": len(expected)-len(missing), "total": len(expected), "missing": missing}
    return report


if __name__ == "__main__":
    report = reconcile()
    print(json.dumps(report, indent=2, ensure_ascii=False))
    Path("reports/acceptance.json").write_text(json.dumps(report, indent=2))
    if any(s["missing"] for s in report.values()):
        raise SystemExit("Cenário obrigatório sem teste aprovado")
