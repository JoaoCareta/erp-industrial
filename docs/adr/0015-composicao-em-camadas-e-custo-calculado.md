# 0015: a composição sobe em camadas e o custo é calculado

Data: 08/12/2026. Situação: aceita. Revista, quanto ao que entra no subproduto, pela [0027](0027-subproduto-de-subproduto.md): ele leva também outro subproduto.

## Contexto

A ficha do produto guardava tudo numa camada só: cada linha de peça trazia o roteiro, o corte e os minutos por kit, e as matérias-primas ficavam soltas no fim da ficha, por kit. A mesma peça em dois produtos tinha dois roteiros, que podiam divergir; a placa que a peça consome não ficava ligada à peça; e o custo só existia na simulação de Custos, pelo preço gravado de cada material, com o subproduto sem preço. O cliente aprovou em 07/12/2026 o modelo em camadas (matéria-prima → subproduto → peça → produto) e, no mesmo dia, as decisões da segunda rodada (`docs/plano-composicao-por-peca.md`).

## Decisão

- **Cada coisa é cadastrada uma vez, no nível em que existe.** A matéria-prima é comprada e é a única com preço próprio. O subproduto (`SubproductSheet`, `body.kind = "subproduct"`) é feito só de matéria-prima, por unidade, com ao menos uma etapa. A peça (`PartSheet`, `body.kind = "part"`) é feita de subprodutos e matérias-primas (`PartInput`), por peça, com o roteiro, o corte e o "Consumido em" de cada insumo; uma peça é a mesma em qualquer produto. O produto (`Sheet`) escolhe as peças e as quantidades por kit (`PieceLine` sem roteiro) e, às vezes, um item direto (`MaterialLine`), matéria-prima ou subproduto. As três fichas moram nas tabelas `draft` e `publication`; o corpo sem `kind` é de produto.
- **A versão do produto congela as fichas das peças.** A publicação grava em `PublicationSnapshot.partSheets` a última ficha publicada de cada peça (`PartVersion`: a versão e a cópia) e calcula dela o kit que Produção, Custos e Estoque já leem: materiais = itens diretos + Σ quantidade por kit × insumo por peça; minutos = Σ quantidade por kit × minutos por peça. A peça sem ficha publicada recusa a publicação do produto. A peça não congela a ficha do subproduto: a OS reserva o subproduto pronto. Republicar a ficha da peça não muda a versão do produto, que fica desatualizado (`Republication`) até "Publicar nova versão". O corpo antigo, com o roteiro na linha e sem `partSheets`, continua lido igual, e nenhum `publication.body` é reescrito ([ADR 0004](0004-publicacao-com-corpo-gravado.md)); a conversão assistida (`Conversion`) só cria rascunhos.
- **O custo é calculado com o preço do dia, nunca digitado.** `CostRollup` soma, a cada leitura, as matérias-primas pelo preço em uso e a mão de obra pelos minutos de cada etapa ao R$/hora dela, e sobe um nível por vez: o subproduto entra na peça pelo custo calculado da ficha dele, e a peça entra no kit pela ficha congelada na versão. Mudou o preço da matéria-prima, muda o custo de tudo que a usa, sem republicar nenhuma ficha. A conta usa precisão cheia e só a saída tem duas casas ([ADR 0008](0008-dinheiro-com-duas-casas.md)); preço ou R$/hora ausente deixa o custo indeterminado, nunca zero. Publicada a ficha do subproduto, Compras recusa o preço digitado dele, e o preço em uso dele vem `calculated`.
- **O preço em uso é o mais recente** entre o digitado (`MaterialPrice`) e a última compra (`PurchaseMath.inUse`, `MaterialPrice.prevailsOver`): o digitado mais recente vale nos dois métodos; a compra mais recente vale pelo método escolhido (última ou média). No mesmo dia, vale a compra.

## Consequências

- O kit tem custo, materiais e minutos por etapa já na publicação; a mesma peça tem um roteiro só; a placa fica ligada à peça que a consome.
- O custo mostrado acompanha o preço do dia: a versão publicada fixa a composição, não o custo.
- A ficha do produto ganha um nível de indireção: o editor mostra o calculado (materiais, minutos e custo) do rascunho salvo, e a peça republicada lista os produtos desatualizados.
- O "Usado em" do Estoque e a recusa de ciclo leem os insumos das fichas de subproduto e de peça, inclusive os congelados na versão do produto.
- Testes que protegem a decisão: `ProductOfPartsTest#thePublicationFreezesThePartSheetsAndCalculatesTheKit()`, `ProductOfPartsFlowTest#theKitOfThePlanCostsTheSameByItsPartsAndInTheSimulation()`, `KitCostTest#theKitOfThePlanCostsFiveReaisAndFourteenCents()`, `CostRollupTest#theCostKeepsFullPrecisionUntilTheOutput()`, `PurchasingRulesTest#aPriceTypedAfterTheLastPurchaseIsUsedByBothMethods()`, `PurchasingRulesTest#aPurchaseAfterTheTypedPriceUsesTheChosenMethod()`, `PublishedBodyTest#theOldFormatWithRouteOnThePieceReadsTheSame()`, `PublishedBodyTest#theFormatByPartSheetsReadsTheSame()`, o `OutdatedProductsFlowTest`, o `ConversionFlowTest` e o `UsedInFlowTest`.

## Justificativa na documentação

As camadas e a regra do preço em uso são do cliente. A documentação sustenta a conta e o congelamento:

- [Java: MathContext](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/MathContext.html): `DECIMAL128` tem 34 dígitos de precisão, o que deixa os níveis somarem sem arredondar no meio.
- [Java: BigDecimal](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/BigDecimal.html): a divisão sem fim, como 1 por 3, lança exceção quando se pede o resultado exato; por isso o rateio da peça e do kit divide com um `MathContext`.
- [MariaDB: tipo JSON](https://mariadb.com/docs/server/reference/data-types/string-data-types/json): o texto gravado é mantido como veio, e a ficha da peça congelada na versão do produto não muda com a tabela.
