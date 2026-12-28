# 0022: o Tempo vale por ciclo e o insumo da ficha aceita rendimento

Data: 15/12/2026. Situação: aceita. Revê o [0018](0018-quantidade-da-ficha-com-quatro-casas.md) no que ele descartou: digitar o rendimento no lugar da quantidade. O bloco do laser saiu na [0023](0023-corte-a-laser-deixa-de-ser-regra-do-sistema.md).

## Contexto

O bloco fixo "Cálculo do corte a laser" faz três contas que os campos do setor não faziam: divide os minutos do corte pelas peças de um ciclo, divide a placa pelas peças que ela rende e reserva a placa por corte inteiro, de 2 em 2. Com os campos do próprio cliente, o tempo tem duas casas e a quantidade, quatro: 45 min ÷ 1.700 peças vira 0,03 (13% a mais) e 1 placa ÷ 850 peças vira 0,0012 (2% a mais). O cliente quer que os campos que ele cria façam a mesma conta, para o bloco fixo poder sair depois. Foram descartados a fórmula livre escrita pelo cliente (um erro de digitação muda custo e reserva sem ninguém notar) e ligar o Tempo a um parâmetro Número pelo nome (renomear o parâmetro no setor quebraria as fichas).

## Decisão

- **O Tempo ganha "a cada".** `StepParameter.every: Int?`: 120 min a cada 474 peças. Vazio vale 1, e todo Tempo que já existe continua igual. `StepParameter.minutesEach()` é a única divisão, em `DECIMAL128`; `RouteStep.minutes()` a soma. Vale em qualquer setor e nas três fichas, na unidade da ficha (peça, unidade do subproduto, kit). A publicação por kit multiplica só os minutos.
- **O insumo da peça ganha o rendimento.** `PartInput.piecesPerUnit` (1 PL rende 237 peças) no lugar de `perPiece`, e `PartInput.unitsPerCycle` (sai de 2 em 2; vazio, 1). `consumed`, `published` e `kitMaterials` só perguntam a `PartInput.yields()`, então a reserva, a baixa, o custo e a prévia dão o mesmo número.
- **A Produção não muda para a peça.** A OS já recebia o rendimento de cada insumo (`PublishedInput.piecesPerPlate` e `platesPerCut`); o digitado chega pelos mesmos campos.
- **A matéria-prima do subproduto também aceita rendimento** (16/12/2026, pedido do cliente: "1 GL rende 270 placas" no lugar da fração 0,0037). `SubproductMaterial.unitsYielded`, no lugar de `perUnit`. A conta é exata e não há "sai de": a OS de 10 placas reserva e baixa 0,037037 GL, e a de 270, 1 GL. A tinta sai do galão aos poucos; a placa da peça, não, e por isso a peça segue por ciclo inteiro. Na OS, o insumo com rendimento e sem `platesPerCut` é o que sai pela fração; `yieldedUnits` é a única conta, na reserva e na baixa, e divide só no fim, em seis casas.
- **Os quatro números são inteiros de 1 a 100.000** (`SheetLimits.PER_CYCLE`), na tela e na API. O leitor de JSON passou a recusar número quebrado em campo inteiro (`ACCEPT_FLOAT_AS_INT` desligado no `ValueJson`): antes, 4.5 virava 4 sem aviso, em qualquer rota.
- **A tela mostra a conta ao lado**: "= 0,2532 min por peça", "= 0,0042 PL por peça". É o que denuncia o "a cada" esquecido: "= 120 min por peça".
- **O "Planejamento laser" vira "Planejamento por ciclo"** (`cyclePlan.ts`): uma linha por Tempo com "a cada"; uma tabela e um total por etapa, nunca somados.

## Consequências

- A mesma peça dá, pelos campos do setor, os mesmos tempo, custo, reserva, baixa e planejamento que dava pelo bloco do laser. Dois Tempos na mesma etapa somam, cada um pelo ciclo dele.
- As peças aparecem em dois lugares (237 no insumo, 474 no tempo). É o preço de não amarrar um campo ao outro.
- O insumo da peça com rendimento sai em unidades inteiras, mesmo com "sai de" vazio: a tinta em galão digitada por rendimento na ficha da peça reserva 1 galão na OS pequena. Para baixar a fração ali, vale a quantidade por peça (0,0037 GL, [ADR 0018](0018-quantidade-da-ficha-com-quatro-casas.md)). Na ficha do subproduto, o rendimento já baixa a fração.
- Nenhuma migração: os campos moram no JSON do rascunho e da versão, e a versão publicada antes é lida igual ([ADR 0004](0004-publicacao-com-corpo-gravado.md)). Depois da primeira ficha publicada com eles, voltar o sistema a uma versão anterior deixa de ser opção, porque ela não conhece os campos.
- Fica de fora o rendimento no item direto do produto.
- Testes que protegem a decisão: `RouteTest#minutesAreDividedByTheUnitsOfEachCycle()`, `PartSheetTest#theYieldAndTheTimePerCycleCountTheClientSheets()`, `PartSheetTest#twoTimesOfAStepAddUpEachByItsCycle()`, `PublishedBodyTest#theBodyWithTheTimePerCycleAndTheYieldReadsTheSame()`, `MaterialUseFlowTest#theInputWithAYieldIsReservedAndConsumedByTheWholeCycle()`, `SubproductSheetTest#theYieldReachesTheOrderWithoutTheWholeUnit()`, `ProductionRulesTest#theYieldWithoutACycleReservesTheExactFraction()`, `SubproductOrderFlowTest#theYieldOfTheRawMaterialReservesAndConsumesTheExactFraction()`, `PartCostTest#theInputThatYieldsThreePiecesCostsAThirdOfTheBoard()` e, na tela, `cycle-plan.test.tsx › a ficha só com campos do setor mostra uma tabela e um total por etapa, do produto inclusive` `cycle.spec.ts › a peça só com os campos do setor reserva por ciclo, custa a fração exata e entra no planejamento` e `subproduct-yield.spec.ts › a tinta por rendimento custa e reserva a fração exata, e o rascunho reaberto se identifica`.

## Justificativa na documentação

O "a cada" e o rendimento são pedidos do cliente. A documentação sustenta a conta e a recusa:

- [Java: MathContext](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/MathContext.html): `DECIMAL128` divide com 34 dígitos, e os 120 minutos por 474 peças não perdem a precisão que as duas casas perdiam.
- [Jackson: DeserializationFeature](https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/DeserializationFeature.html): `ACCEPT_FLOAT_AS_INT` decide se um número com casas pode virar inteiro. Desligado, o 4.5 num campo inteiro é recusado.
