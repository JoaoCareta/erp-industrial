# 0016: todo campo digitado tem no máximo duas casas

Data: 09/12/2026. Situação: aceita; revista pelo [0018](0018-quantidade-da-ficha-com-quatro-casas.md) na quantidade de matéria-prima das fichas, que passa a ter quatro casas.

## Contexto

O [ADR 0008](0008-dinheiro-com-duas-casas.md) limitou o dinheiro a duas casas. Os demais decimais que a pessoa digita (quantidade de compra, entrada e saldo inicial do estoque, ajuste do apontamento, quantidades e minutos das fichas, espessura e minutos por corte, comissão, imposto e margem do canal, limite da reposição) seguiam aceitando até seis casas, a precisão do razão do estoque. Em 08/12/2026 o cliente decidiu que todo campo decimal digitado, seja tempo, peso ou quantidade, tem no máximo duas casas, sem exceção. A planilha tinha coeficientes como 0,13333 e 0,0164 placa por kit e 0,002 kg de cola por peça; com a decisão eles passam a ser digitados com duas casas (0,13, 0,02, 0,01).

## Decisão

- **O kernel diz quantas casas o digitado tem.** `Limits.TYPED_SCALE = 2`; `BigDecimal.fitsTyped()` confere positivo (ou zero), até 12 inteiros e no máximo duas casas; `requireTyped()` recusa com `TYPED_DECIMALS_REFUSAL`, "Informe no máximo 2 casas decimais"; `roundedTyped()` arredonda meio para cima. `DecimalText.parse` passa por `requireTyped`, então todo texto decimal da API (compra, estoque, ajuste, canal) recusa a terceira casa com 400.
- **A recusa fica na borda do que se digita, não no domínio inteiro.** As fichas conferem o digitado pelo `typed()` (`Sheet.typed()`, `PartSheet.typed()`, `SubproductSheet.typed()`, em `RouteRules.kt`) só nos controladores que recebem o rascunho; o `validate()` delas segue aceitando as seis casas, para publicar, republicar e converter o que foi salvo antes. A reposição confere `threshold` por `requireTyped`. Chamadas internas (republicação, reserva da OS, custo) nunca passam pela recusa.
- **O calculado a partir do digitado é arredondado ao virar ficha.** A conversão para a ficha da peça (`Conversion.partSheet`) divide o material da etapa pela quantidade e arredonda meio para cima a duas casas: 0,25 por kit de 3 peças dá 0,08 por peça.
- **A conta interna mantém a precisão.** O razão (`Quantity`, seis casas), o custo unitário, o rateio e a soma do kit não mudam: a OS reserva quantidade por kit × kits com a precisão cheia. A versão publicada não é reescrita ([ADR 0004](0004-publicacao-com-corpo-gravado.md)).
- **A tela corta a terceira casa enquanto se digita e abre o salvo arredondado.** `DECIMAL` (`frontend/packages/shared/src/domain/decimal.ts`) aceita duas casas; `decimalRefusal` dá a mesma recusa do servidor ao número bem formado com mais casas. Desde 11/12/2026 (varredura, V22) todo campo decimal digitado passa pelo `AmountInput`, como o dinheiro: o `EntryInput` decimal, o `DecimalForm` e o `NumberInput` (campo guardado como número) cortam a terceira casa ao digitar, em vez de recusar só ao enviar. O valor salvo ou calculado com mais casas abre no editor por `typedDecimal`/`typedNumber`, meio para cima (0,125 abre como 0,13); a versão publicada mostrada fora do editor continua com o valor gravado.
- **O sinal de menos é cortado em todo campo digitado, menos nos do canal de venda.** O `moneyText` descarta o "-" a cada tecla (`"-1"` vira `"1"`); os campos de taxa, referência e taxa fixa do canal pedem `keepSign`, mantêm o "-" e recusam o negativo com a frase ("Informe um percentual sem o sinal de menos.", "Informe um valor sem o sinal de menos.", Terceiro dia, Q1-05), porque o corte silencioso fazia "-5" virar uma comissão de 5%.

## Consequências

- Uma regra só para dinheiro, tempo, peso e quantidade digitados; a recusa tem o mesmo texto na tela e na API.
- O coeficiente que precisava de mais casas (0,13333 placa por kit) perde precisão ao ser digitado de novo; a ficha publicada antes continua valendo até a próxima versão. A placa do corte segue exata, porque é contada pelas peças por placa, não digitada.
- Abrir uma ficha antiga no editor e salvar sem mexer grava os números arredondados.
- Testes que protegem a decisão: `KernelValuesTest#typedDecimalsTakeAtMostTwoPlaces()`, `SheetTest#whatIsTypedInTheSheetTakesAtMostTwoPlaces()`, `PartSheetTest#whatIsTypedInThePartSheetTakesAtMostTwoPlaces()`, `SubproductSheetTest#whatIsTypedInTheSubproductSheetTakesAtMostTwoPlaces()`, `ConversionTest#aRoutedLineBecomesAPartSheetWithTheMinutesPerPiece()`, `EngineeringTest#aDraftTakesTwoPlacesAndFourInTheMaterialQuantity()`, `PartSheetFlowTest#aPartSheetTakesTwoPlacesAndFourInTheQuantityPerPiece()`, `SubproductSheetFlowTest#aSubproductSheetTakesTwoPlacesAndFourInTheQuantityPerUnit()`, `StockTest#checksPrecisionUnitAndHistoricalCatalog()`, `ProductionOrderTest#purchaseQuantityIsAPositiveDecimalWithUpToTwoPlaces()` e, na tela, `shared.test.tsx › o valor salvo ou calculado com mais casas abre no campo arredondado meio para cima`.

## Justificativa na documentação

As duas casas no que se digita são regra do cliente. A documentação sustenta como o sistema a cumpre:

- [Java: BigDecimal](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/BigDecimal.html): a escala, quando positiva, é o número de casas à direita da vírgula. É o que `fitsTyped()` confere, sem passar por ponto flutuante.
- [Java: RoundingMode](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/RoundingMode.html): `HALF_UP` arredonda ao vizinho mais próximo e, no empate, para cima, como `roundedTyped()` faz ao abrir o valor antigo.
- [MDN: validação de formulário](https://developer.mozilla.org/en-US/docs/Web/HTML/Guides/Constraint_validation): a validação no navegador não dispensa a do servidor, e as duas devem ser coerentes. Por isso o corte ao digitar tem a mesma recusa na API.
