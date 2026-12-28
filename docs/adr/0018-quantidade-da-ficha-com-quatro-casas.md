# 0018: a quantidade de matéria-prima digitada na ficha tem quatro casas

Data: 11/12/2026. Situação: aceita. Revê o [0016](0016-campo-digitado-com-duas-casas.md) só na quantidade de matéria-prima das fichas.

## Contexto

O [ADR 0016](0016-campo-digitado-com-duas-casas.md) limitou todo decimal digitado a duas casas, inclusive as quantidades das fichas. Em 11/12/2026 o cliente mostrou o caso que as duas casas não cobrem: 1 GL de tinta rende 270 placas, então cada placa leva 0,0037 GL; com duas casas a ficha só aceita 0,00 (recusado) ou 0,01 (2,7 vezes a tinta real). Digitar o rendimento ("1 GL para 270 placas") em vez da quantidade foi descartado. O cliente decidiu aceitar quatro casas na quantidade de matéria-prima das três fichas; o resto continua com duas.

## Decisão

- **O kernel tem a exceção com nome.** `Limits.SHEET_QUANTITY_SCALE = 4`; `requireSheetQuantity()` recusa a quinta casa com `SHEET_QUANTITY_REFUSAL`, "Informe no máximo 4 casas decimais"; `roundedTyped(scale)` arredonda meio para cima a duas casas ou, com a escala, a quatro. O `TYPED_SCALE`, o `requireTyped()` e o `DecimalText.parse` seguem com duas.
- **Quais campos.** A quantidade de matéria-prima das fichas: no subproduto, a quantidade por unidade (`SubproductMaterial.perUnit`); na peça, a quantidade por peça (`PartInput.perPiece`); no produto, a quantidade do item direto (`MaterialLine.quantity`) e a do parâmetro Material da etapa (`StepParameter.quantity`). O `typed()` das fichas (`RouteRules.kt`) confere essas com `requireSheetQuantity()` e o resto (minutos, espessura, minutos por corte, valor do parâmetro Número) com `requireTyped()`. Minuto, dinheiro, compra, estoque, apontamento, canal e reposição ficam com duas casas.
- **A conversão arredonda o material a quatro casas.** `Conversion.partSheet` divide o material da etapa pela quantidade de peças e arredonda meio para cima a quatro casas (0,25 por kit de 3 peças dá 0,0833 por peça); os minutos por peça seguem com duas.
- **A tela segue a mesma regra.** `SHEET_QUANTITY_DIGITS = 4` e `SHEET_QUANTITY_REFUSAL` (`frontend/packages/shared/src/domain/decimal.ts`); `parseDecimal`, `parsePositiveDecimal`, `hasExtraPlaces`, `decimalRefusal`, `typedDecimal`, `typedNumber`, `moneyText` e o `AmountInput`/`NumberInput` (`places`) recebem as casas, com duas por padrão. Os campos "Quantidade por unidade", "Quantidade por peça", "Quantidade por kit" do item direto e "Quantidade de {material} por {kit}" da etapa cortam a quinta casa ao digitar e abrem o salvo arredondado a quatro. O `JsonDecimal`, só usado nessas quantidades, aceita quatro casas. O `hasUntypedNumber` confere as chaves `quantity`, `perPiece` e `perUnit` com quatro casas, então a ficha com 0,0037 não pede gravar o rascunho de novo antes de publicar.
- **O que não muda.** O `validate()` das fichas segue aceitando as seis casas do razão para a ficha salva; a conta interna (reserva da OS, custo, prévia do kit) já usava a precisão cheia, e as telas que mostram a ficha publicada usam o `displayQuantity` ou até seis casas.

## Consequências

- 0,0037 GL de tinta por placa entra na ficha como o cliente calcula; a reserva da OS e o custo usam esse valor exato.
- A recusa tem dois textos: "Informe no máximo 2 casas decimais" no resto da ficha e "Informe no máximo 4 casas decimais" na quantidade de matéria-prima.
- A ficha publicada antes com duas casas continua igual; a que tinha mais de quatro (antiga, de seis casas) abre arredondada a quatro e grava o arredondado antes de publicar.
- Testes que protegem a decisão: `KernelValuesTest#sheetQuantitiesTakeAtMostFourPlaces()`, `SheetTest#theMaterialOfTheSheetTakesFourPlaces()`, `PartSheetTest#theQuantityPerPieceTakesFourPlaces()`, `SubproductSheetTest#theQuantityPerUnitTakesFourPlaces()`, `ConversionTest#aRoutedLineBecomesAPartSheetWithTheMinutesPerPiece()`, `EngineeringTest#aDraftTakesTwoPlacesAndFourInTheMaterialQuantity()`, `PartSheetFlowTest#aPartSheetTakesTwoPlacesAndFourInTheQuantityPerPiece()`, `SubproductSheetFlowTest#aSubproductSheetTakesTwoPlacesAndFourInTheQuantityPerUnit()` e, na tela, `shared.test.tsx › a quantidade de matéria-prima da ficha aceita quatro casas e recusa a quinta`, `decimal-input.test.tsx › o campo da quantidade de matéria-prima da ficha corta a 5ª casa` e `engineering-draft.test.tsx › o rascunho com a quantidade de material em quatro casas retomado e publicado não grava de novo`.

## Justificativa na documentação

As quatro casas na matéria-prima da ficha são regra do cliente. A documentação sustenta como o sistema a cumpre:

- [Java: BigDecimal](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/BigDecimal.html): a escala diz quantas casas o número tem, e cada campo pode ter a sua. `requireSheetQuantity()` confere quatro, e `requireTyped()`, duas.
- [MariaDB: DECIMAL](https://mariadb.com/docs/server/reference/data-types/numeric-data-types/decimal): a coluna guarda um número exato com as casas declaradas. O razão tem seis (`decimal(18,6)`), então 0,0037 entra sem perda.
