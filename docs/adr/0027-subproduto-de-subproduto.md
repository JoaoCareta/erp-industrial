# 0027: o subproduto leva outro subproduto, sem limite de níveis

Data: 19/12/2026. Situação: aceita. Revê, quanto ao que entra no subproduto, a [0015](0015-composicao-em-camadas-e-custo-calculado.md).

## Contexto

O [ADR 0015](0015-composicao-em-camadas-e-custo-calculado.md) recusava o subproduto dentro do subproduto (decisão 3 da composição): a Engenharia aceitava só matéria-prima, o cadastro não deixava a matéria-prima de um subproduto virar subproduto e a soma do custo descia um nível só. O cliente trouxe o caso: ele faz o subproduto 1, guarda no estoque e, com ele, faz o subproduto 2. Sem isso, ele teria de repetir na ficha do segundo tudo o que está na do primeiro, e o estoque do primeiro nunca baixaria.

## Decisão

- **O insumo do subproduto é matéria-prima ou outro subproduto**, em quantos níveis forem. Peça e produto não entram, nem o próprio subproduto ("A ficha não pode consumir o material que ela mesma produz"). O insumo pode ser um subproduto ainda sem ficha publicada.
- **Só o ciclo é recusado**, direto ou por outra ficha (`Composition.requireAcyclic`): "A ficha forma um ciclo com outra ficha publicada". A conferência é na publicação e na exclusão que traz uma versão de volta, sob a trava do catálogo do grupo; o rascunho salva. Ela lê a última versão de todas as fichas do grupo (`MaterialReferenceRepository.feeds`), inclusive a do cadastro inativo e a do subproduto que voltou a matéria-prima, porque os dois podem voltar a valer. Por isso nenhuma versão sai da ficha guardada de quem não é mais subproduto.
- **O custo soma todos os níveis.** `CostRollup.calculated` calcula de baixo para cima as últimas fichas publicadas que `CompositionCatalog.nested` entrega: nova versão da ficha de baixo ou novo preço muda o custo das de cima, sem republicar nenhuma. O subproduto sem ficha publicada entra pelo preço em uso; o que falta em qualquer nível deixa o custo indeterminado e é dito uma vez.
- **Uma OS por nível, criada por uma pessoa.** A OS do subproduto 2 reserva e baixa o subproduto 1 do estoque, como qualquer material da ficha. Se ele falta, a OS libera com falta e oferece "Criar OS de subproduto", que já existia; conferida essa OS, a de cima reserva sozinha. O sistema não abre a cadeia inteira.
- **A baixa continua pela fração exata** da ficha ([ADR 0022](0022-tempo-por-ciclo-e-rendimento-do-insumo.md)).

## Alternativas

- Limitar a dois níveis: a regra ficaria mais difícil de explicar que "sem ciclo" e o próximo caso do cliente pediria outra mudança.
- Congelar a ficha do subproduto 1 na versão do 2, como a da peça no produto: a OS reserva o subproduto pronto, e não os insumos dele; congelar só prenderia o custo.
- Abrir as OS de todos os níveis de uma vez: decide pela pessoa quanto produzir de cada um, quando o estoque já pode ter parte.
- Somar o custo com uma leitura por nível: leitura em laço. Uma consulta recursiva traz os níveis de uma vez.

## Consequências

- A matéria-prima de um subproduto publicado pode virar subproduto e ganhar a ficha dela. As recusas antigas do cadastro, da saída da ficha de produto e da exclusão de versão saíram.
- As mensagens e a tela da ficha do subproduto dizem "insumo", como a da peça.
- Nenhuma migração: o corpo publicado não muda de forma ([ADR 0004](0004-publicacao-com-corpo-gravado.md)).
- Protegem a decisão: `SubproductSheetTest#aSubproductIsMadeOfRawMaterialsAndOtherSubproducts()`, `SheetTest#aSubproductIsNotMadeOfWhatItGoesInto()`, `SubproductSheetFlowTest#onlyASheetThatClosesACycleIsRefused()`, `VersionRemovalFlowTest#aSubproductVersionThatWouldCloseACycleDoesNotReturn()`, `CommandRacesTest#twoPublicationsNeverCloseACycle()`, `CostRollupTest#aSubproductMadeOfAnotherCostsEveryLevelBelow()`, `ItemCostTest#aSubproductMadeOfAnotherCostsEveryLevelBelow()`, `SubproductOrderFlowTest#aSubproductMadeOfAnotherIsProducedFromTheStockOfTheFirst()` e `subproduct-levels.spec.ts`.

## Justificativa na documentação

A cadeia sem limite de níveis é pedido do cliente. A documentação sustenta a leitura:

- [MariaDB: CTE recursiva](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/common-table-expressions/recursive-common-table-expressions-overview): a consulta se repete até não trazer linha nova, própria para hierarquia, e o `UNION` descarta o que já apareceu. É assim que `CompositionCatalog.nested` traz todos os níveis numa leitura e termina mesmo se houver um ciclo.
- [Java: MathContext](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/MathContext.html): `DECIMAL128` mantém 34 dígitos, e o custo sobe de nível em nível sem arredondar no meio.
