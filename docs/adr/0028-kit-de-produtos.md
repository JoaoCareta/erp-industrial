# 0028: o kit de produtos é um produto marcado, montado por OS com produtos do estoque de acabados

Data: 21/12/2026. Situação: aceita.

## Contexto

O cliente vende conjuntos de produtos prontos numa caixa: o Kit Ninja leva 1 Bandana, 2 Kunais e 2 Shurikens, mais a caixa e o papel, e passa pela Embalagem. Cada produto continua sendo vendido sozinho, do mesmo estoque. O kit montado tem saldo próprio, e a montagem precisa aparecer no Kanban e na produtividade, como as outras etapas da fábrica.

No código, `kit` já é a unidade do produto acabado (`KitBalance`, `perKit`, `receiveKits`, `SeparatedKits`). O conceito novo precisa de outro nome.

## Decisão

- **O kit é um produto marcado como kit** (`item.is_bundle`, só em `Kind.PRODUCT`, como `is_subproduct` é só em material). Na tela, ele aparece como o tipo "Kit" nos Cadastros e em "Ficha de". Como por baixo é um produto, Vendas, estoque de acabados, inventário inicial, preço base e preço por canal funcionam sem mudança. Um produto ou kit com versão publicada não troca de tipo (`CatalogRules.requireBundleKept`).
- **No código, o nome é `bundle`** (`isBundle`, `BundleLine`, `bundle_component`, `bundle_separated`). O glossário registra: Kit (tela) = bundle (código).
- **A ficha do kit leva só produtos acabados** (`Sheet.bundleLines`, com a quantidade por unidade do kit), itens diretos e o roteiro do kit. Não leva peça, subproduto nem outro kit, e a ficha do produto não leva produtos (`Sheet.validate`). O produto do kit é ativo, não é kit e vai para o estoque de acabados. O rascunho aceita produto sem ficha publicada, mas o kit só publica quando cada produto dele tem a sua (`PublicationSnapshot.requireProductSheets`), como a peça no produto. Até 22/12/2026 a publicação aceitava, porque o saldo pode vir só do inventário inicial; o cliente preferiu a recusa com o nome do produto que falta.
- **A ficha do kit exige ao menos uma etapa** ("Inclua uma etapa no roteiro do kit"). Sem etapa, a caixa não teria quando baixar e a montagem não passaria pelo Kanban.
- **A ficha não congela a versão dos produtos.** Um produto acabado é estoque pronto. A publicação copia só o código, o nome e a quantidade (`PublishedBundleLine`). O custo usa sempre a última ficha publicada de cada produto, como no subproduto ([ADR 0027](0027-subproduto-de-subproduto.md)).
- **A OS do kit copia os produtos** (`production_order.bundle_lines`) e não tem peças. As unidades entram na 1ª etapa do kit só pela separação (`RoutingProgress.kits` é zero). O item direto sai na última etapa, pelas unidades embaladas.
- **A separação do kit reusa `assembly_separation`.** Os produtos por unidade ficam numa tabela nova do Estoque, `bundle_component`. O Estoque mantém `finished_stock.bundle_separated` e `bundle_used` em sincronia com as separações da OS a cada mudança delas: criar, cancelar, encerrar, perder, conferir e recontar. A conta é a diferença calculada no domínio (`Bundles.effects` e `Bundles.shifts`): primeiro o que devolve, depois o que tira, sempre com `update … where … >= ?`.
  - Separados para kit = por unidade × (separado − consumido). Eles saem do disponível, não do físico.
  - Usados em kits = por unidade × conferido. Eles saem do físico.
- **A perda no roteiro do kit devolve os produtos ao disponível.** Só a matéria-prima já baixada se perde. O estorno do apontamento devolve os produtos à separação. A recontagem para menos devolve os produtos à separação ou, com a OS encerrada, ao disponível. O encerramento e o cancelamento devolvem o que a separação ainda segurava.
- **O Planejamento separa pelo disponível de acabados.** A separação trava os produtos em ordem e confere o disponível de cada um (`AssemblyRules.requireFree`, "Saldo livre insuficiente para {produto}"). A capacidade vem do disponível dividido pela quantidade por unidade (`Capacity.bundle`).
- **O custo do kit** é Σ custo da última ficha publicada de cada produto × a quantidade (`ItemCost.products`), mais os materiais e as etapas. No rascunho, o produto sem ficha publicada deixa o custo indeterminado (`CostGap.SHEET`, "falta a ficha publicada de …").

## Alternativas

- **Montagem direta, com botões Montar e Desmontar e a venda montando na hora.** É menor e cobre a separação na hora da venda. Mas a montagem não apareceria no Kanban nem na produtividade, e a embalagem precisaria de um caminho de baixa fora da OS.
- **Kit sem saldo próprio, vendido direto do saldo dos produtos.** O cliente quer o saldo do kit montado.
- **Separação do kit em `assembly_component`.** A tabela tem FK para `piece_account`, e o produto não tem conta de peça.
- **Movimentar `bundle_separated` e `bundle_used` em cada serviço que mexe na separação.** Seriam seis caminhos com a mesma conta. A sincronia pela diferença mantém a regra num lugar só, no domínio do Estoque.

## Consequências

- Fora deste ADR, para depois: a separação na hora da venda (vender o kit sem kit montado), desmontar kit e kit dentro de kit.
- Estoque › Produtos e Vendas mostram "Separados para kit" e "Usados em kits" para o físico e o disponível continuarem fechando a conta. A correção do inventário inicial de um produto não desce abaixo do que os kits seguram (substituída pelo ajuste do estoque, [0055](0055-ajuste-do-estoque.md), que pode deixar o disponível negativo).
- A devolução é do kit inteiro, e o kit bom volta ao estoque do kit, como a de qualquer produto.
- Migrações: V37 (`item.is_bundle`), V38 (`finished_stock.bundle_separated`/`bundle_used`, `bundle_component` só de inclusão) e V39 (`production_order.bundle_lines`).
- Testes que protegem a decisão:
  - Engenharia: `SheetTest#aBundleIsMadeOfProductsAndRawMaterials()`, `EngineeringRulesTest#aPublishedProductKeepsWhatItIs()` e `BundleSheetFlowTest#aBundleTakesOnlyFinishedProducts()`.
  - Estoque e Planejamento: `BundleStockTest#shiftsReleaseBeforeTheyTake()`, `BundleOrderFlowTest#aBundleSeparationTakesTheProductsOutOfTheAvailable()` e `CommandRacesTest#aBundleSeparationAndASaleCannotTakeTheLastProductTwice()`.
  - Produção: `BundleOrderFlowTest#aBundleLostInThePackingGivesItsProductsBackAndTheClosureTheRest()` e `BundleOrderFlowTest#aRecountDownReturnsTheProductsToTheSeparation()`.
  - Custos: `BundleCostTest#aBundleWithoutAProductSheetSaysWhichIsMissing()`.
  - Jornada de tela: `bundle.spec.ts`.

## Justificativa na documentação

O kit montado por OS e com saldo próprio é decisão do cliente. A documentação sustenta a baixa segura do saldo:

- [MariaDB: UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/changing-deleting-data/update): o `WHERE` diz quais linhas mudam. A baixa com `bundle_separated >= ?` não toca a linha sem saldo.
- [Spring: JdbcOperations](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/core/JdbcOperations.html): `update` devolve quantas linhas mudou, e zero vira a recusa.
- [MariaDB: CHECK](https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint): a condição é avaliada antes de incluir ou atualizar, e a linha que a contraria não é gravada. `ck_finished_stock_bundle` segura o total mesmo se o código errar.
