# 0023: o corte a laser deixa de ser regra do sistema

Data: 15/12/2026. Situação: aceita. Completa a [0022](0022-tempo-por-ciclo-e-rendimento-do-insumo.md) e encerra o bloco fixo que ela manteve.

## Contexto

O setor marcado como "Setor de corte a laser" levava à etapa um bloco que o cliente não cadastrou: espessura, peças por placa, minutos por corte e a regra das duas placas por corte. A peça tinha ainda a "Placa do corte". Nenhum outro setor podia ter a mesma conta, e o cliente não podia renomear nem tirar o bloco. Com o "a cada" do Tempo e o rendimento do insumo (ADR 0022), os campos que o cliente cria já dão os mesmos números.

## Decisão

- **Saem do sistema** o bloco "Cálculo do corte a laser", a caixa "Placa do corte", a marca do setor e os campos `cutting`, `plate`, `thicknessMm`, `piecesPerPlate`, `piecesPerCut` e `minutesPerCut` da ficha e da tela. Toda etapa é igual: só tem o que o cliente cadastrou.
- **No contrato, eles ficam só na versão publicada**, que sai como foi gravada: `StoredSheet`, `StoredPartSheet` e `StoredIntermediateProductSheet`. O rascunho e os pedidos de gravação seguem o esquema de hoje, e o `ResponseContractTest` reprova o rascunho com campo antigo.
- **A ficha antiga é traduzida na leitura, e o corpo gravado não muda** ([ADR 0004](0004-publicacao-com-corpo-gravado.md)). No servidor, `SheetJson` acha o formato antigo e `LegacyCut` o traduz, para a versão publicada, o rascunho e o pedido de uma aba aberta antes da atualização. A versão publicada chega à tela como foi gravada, e `legacyCut.ts` faz a mesma tradução num ponto só, ao ler.

| Campo gravado | Vira |
| --- | --- |
| Minutos por corte + peças por placa | Tempo "Tempo de corte": os minutos a cada 2 × as peças por placa, na etapa de corte |
| Minutos por corte + peças por corte, sem peças por placa | O mesmo Tempo, a cada as peças por corte (já contam as duas placas) |
| Insumo com "Placa do corte" | Insumo que rende as peças por placa, sai de 2 em 2, consumido na etapa de corte |
| Espessura (mm) | Número "Espessura (mm)" |
| Só os minutos ou só as peças | Número com o nome do campo, sem conta, como antes |
| `stageMinutes` da etapa de corte, com o bloco completo | Descartado: a conta antiga já o ignorava |
| Linha do produto no formato antigo (tempo por kit) | O ciclo em kits: 98 peças a 2 por kit são "57 min a cada 49 kits". Se não dividem, multiplicam-se os minutos: "171 min a cada 98 kits" |

- A etapa de corte é a marcada na ficha; sem marca, a primeira que cita "cort" ou "laser", ou a primeira do roteiro. É a regra antiga, agora só da tradução. O parâmetro que o cliente já tem com o mesmo nome fica, e o traduzido ganha " (laser)".
- **O setor que tinha a marca ganha os campos** "Espessura (mm)" e "Tempo de corte" (migração `V11__access_turn_cutting_into_parameters.sql`), para os valores traduzidos aparecerem dentro do setor, e não em "Fora do setor". O cliente pode apagar os dois.
- **O custo do intermediário ao encerrar a OS passa a somar o tempo de corte.** A conta do encerramento soma os parâmetros Tempo da etapa, e o tempo do bloco ficava de fora. Vale para a OS criada depois da atualização.
- A coluna `sector.cutting` e a restrição `ck_sector_cutting` ficaram sem uso na primeira entrega, porque a versão anterior ainda no ar as lia ([ADR 0011](0011-migracoes-por-modulo.md)). A entrega seguinte, de 16/12/2026, as tira (migração `V12__access_drop_sector_cutting.sql`).

## Consequências

- Um setor novo, com qualquer nome, faz tudo o que o corte a laser fazia.
- As fichas antigas dão os mesmos minutos, material, reserva e custo, conferidos com as fichas de produção e com a planilha da Vila Natalina (150 kits, 34 ciclos, 2.458 min).
- O planejamento por ciclo perde as colunas Espessura e Peças/placa e o aviso "Parâmetros pendentes", que só o corte tinha. Em toda etapa com tempo por ciclo, as peças que passam por ela sem ele aparecem fora do total: "Sem tempo por ciclo, fora do total: Chalé, Telhado."
- Na ficha nova, o insumo sem "Consumido em" é consumido na primeira etapa, a placa inclusive.
- A ficha antiga publicada sem marcar a "Placa do corte" continua com 1 placa por peça: o sistema não adivinha o que não foi marcado. O cliente publica outra versão com o rendimento.
- A OS guarda os nomes internos `piecesPerPlate` e `platesPerCut` dos insumos: estão nas OS abertas e não aparecem para ninguém.
- O histórico de acessos ainda mostra "Corte a laser" nos eventos gravados antes.
- Depois da primeira ficha publicada com os campos novos, voltar o sistema a uma versão anterior deixa de ser opção, como já dizia a ADR 0022.
- Testes que protegem a decisão: `LegacyCutTest#theSheetsInProductionKeepTheirNumbers()`, `LegacyCutTest#theVillageInTheOldFormatKeepsItsMinutes()`, `LegacyCutTest#theLineCountsTheCycleInKits()`, `PartSheetFlowTest#aSheetWithTheOldLaserBlockBecomesTheFieldsOfTheClient()`, `AccessSchemaTest#theSectorHasNoCuttingMark()`, `UserAdministrationTest#sectorParametersReachTheRouteStepsAndTheOldCuttingMarkIsIgnored()` e, na tela, `legacy-cut.test.ts › a peça publicada vira os campos do cliente` e `cycle-plan.test.tsx › a Vila Natalina 1 em 150 kits dá 34 ciclos e 2.458 min na versão antiga e pelos campos do setor`.

## Justificativa na documentação

A retirada do bloco é decisão do cliente. A documentação sustenta como a ficha antiga continua legível:

- [Jackson: ValueDeserializer](https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/ValueDeserializer.html): é o ponto de extensão para ler um tipo de um JSON que não corresponde às propriedades dele. `SheetJson` o usa para reconhecer o formato antigo e traduzi-lo na leitura.
- [MariaDB: tipo JSON](https://mariadb.com/docs/server/reference/data-types/string-data-types/json): o texto gravado é mantido como veio, então traduzir só na leitura preserva a versão publicada.
