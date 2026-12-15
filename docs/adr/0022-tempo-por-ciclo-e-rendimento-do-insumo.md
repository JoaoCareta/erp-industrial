# 0022: o Tempo vale por ciclo e o insumo da peça aceita rendimento

Data: 15/12/2026. Situação: aceita. Revê o [0018](0018-quantidade-da-ficha-com-quatro-casas.md) no que ele descartou: digitar o rendimento no lugar da quantidade.

## Contexto

O bloco fixo "Cálculo do corte a laser" faz três contas que os campos do setor não faziam: divide os minutos do corte pelas peças de um ciclo, divide a placa pelas peças que ela rende e reserva a placa por corte inteiro, de 2 em 2. Com os campos do próprio cliente, o tempo tem duas casas e a quantidade, quatro: 45 min ÷ 1.700 peças vira 0,03 (13% a mais) e 1 placa ÷ 850 peças vira 0,0012 (2% a mais). O cliente quer que os campos que ele cria façam a mesma conta, para o bloco fixo poder sair depois. Foram descartados a fórmula livre escrita pelo cliente (um erro de digitação muda custo e reserva sem ninguém notar) e ligar o Tempo a um parâmetro Número pelo nome (renomear o parâmetro no setor quebraria as fichas).

## Decisão

- **O Tempo ganha "a cada".** `StepParameter.every: Int?`: 120 min a cada 474 peças. Vazio vale 1, e todo Tempo que já existe continua igual. `StepParameter.minutesEach()` é a única divisão, em `DECIMAL128`; `RouteStep.minutes()` a soma. Vale em qualquer setor e nas três fichas, na unidade da ficha (peça, unidade do subproduto, kit). A publicação por kit multiplica só os minutos.
- **O insumo da peça ganha o rendimento.** `PartInput.piecesPerUnit` (1 PL rende 237 peças) no lugar de `perPiece`, e `PartInput.unitsPerCycle` (sai de 2 em 2; vazio, 1). `PartSheet.yieldOf` responde pelos dois caminhos: a placa do bloco (peças por placa, 2 por corte) e o rendimento digitado. `consumed`, `published` e `kitMaterials` só perguntam a ele, então a reserva, a baixa, o custo e a prévia dão o mesmo número pelos dois.
- **A Produção não muda.** A OS já recebia o rendimento de cada insumo (`PublishedInput.piecesPerPlate` e `platesPerCut`); o digitado chega pelos mesmos campos.
- **Os três números são inteiros de 1 a 100.000** (`SheetLimits.PIECES_PER_PLATE`), na tela e na API. O leitor de JSON passou a recusar número quebrado em campo inteiro (`ACCEPT_FLOAT_AS_INT` desligado no `ValueJson`): antes, 4.5 virava 4 sem aviso, em qualquer rota.
- **A tela mostra a conta ao lado**: "= 0,2532 min por peça", "= 0,0042 PL por peça". É o que denuncia o "a cada" esquecido: "= 120 min por peça".
- **O "Planejamento laser" vira "Planejamento por ciclo"** (`cyclePlan.ts`): uma linha por Tempo com "a cada" e, enquanto o bloco existir, uma por peça pelo bloco; uma tabela e um total por etapa, nunca somados.

## Consequências

- A mesma peça, pelo bloco do laser ou pelos campos do setor, dá os mesmos tempo, custo, reserva, baixa e planejamento. Os dois preenchidos na mesma etapa somam, como já somavam o bloco e o Tempo por peça.
- As peças aparecem em dois lugares (237 no insumo, 474 no tempo). É o preço de não amarrar um campo ao outro.
- O insumo com rendimento sai em unidades inteiras, mesmo com "sai de" vazio: a tinta em galão digitada por rendimento reserva 1 galão na OS pequena. Para baixar a fração, vale a quantidade por peça (0,0037 GL, [ADR 0018](0018-quantidade-da-ficha-com-quatro-casas.md)).
- Nenhuma migração: os campos moram no JSON do rascunho e da versão, e a versão publicada antes é lida igual ([ADR 0004](0004-publicacao-com-corpo-gravado.md)). Depois da primeira ficha publicada com eles, voltar o sistema a uma versão anterior deixa de ser opção, porque ela não conhece os campos.
- Ficam de fora o rendimento na ficha do subproduto e no item direto do produto.
- Testes que protegem a decisão: `RouteTest#minutesAreDividedByTheUnitsOfEachCycle()`, `PartSheetTest#theYieldAndTheTimePerCycleCountTheSameAsTheLaserBlock()`, `PartSheetTest#theLaserBlockAndTheTimePerCycleAddUp()`, `ProductOfPartsTest#thePlateByTheBlockAndThePlateByTheYieldAddUpInTheKit()`, `PublishedBodyTest#theBodyWithTheTimePerCycleAndTheYieldReadsTheSame()`, `MaterialUseFlowTest#theInputWithAYieldIsReservedAndConsumedByTheWholeCycle()`, `PartCostTest#theInputThatYieldsThreePiecesCostsAThirdOfTheBoard()` e, na tela, `cycle-plan.test.tsx › a Vila Natalina 1 em 150 kits dá 34 ciclos e 2.458 min pelo bloco do laser e pelos campos do setor`.
