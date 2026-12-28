# 0014: o estoque de peças mora no Estoque

Data: 07/12/2026. Situação: aceita; ampliada pelo [0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md), que também troca quem lança movimento de peça.

## Contexto

O saldo de cada peça (as que passam pela última etapa de uma OS de montagem, os lançamentos manuais e as separações para montagem) era do Planejamento. Quem tem só o Estoque não via o saldo, e cada lançamento ficava dividido entre dois contextos: o movimento no Planejamento e a separação e a trava da conta da peça (`piece_account`) no Estoque. Duas alternativas foram descartadas: o Estoque ler por contrato com o Planejamento como dono, e a aba ler a rota do Planejamento (quem tem só o Estoque receberia 403).

## Decisão

- O Estoque é dono do saldo e dos lançamentos de peças: `PartMove`, `PartLedger` e `PartStockService`, a tabela `piece_movement` (sem migração, só troca de dono no `TableOwnershipTest`, e continua `GROWS`) e a trava `piece_account`, a mesma das separações.
- A Produção informa as peças concluídas pela SPI `CompletedParts`, declarada na `stock-api` ([ADR 0002](0002-spi-na-api-do-consumidor.md)) e implementada pelo `OrderService`. A regra de hoje não muda: a peça entra no saldo ao passar pela última etapa do roteiro.
- O Planejamento lê o saldo por `PartStock.balances`, da `stock-api`, como já lê as separações. A separação para montagem continua nele, com `planning.write`, que passa a se chamar "Separar peças para montagem".
- ~~Só `admin.open` lança movimento de peça, a mesma regra do custo do inventário inicial. Quem tem `stock.open` consulta. `stock.write` e `planning.write` sozinhos não lançam.~~ Substituída pelo [0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md): lança quem tem `stock.open` e `stock.write`, e o administrador continua lançando; `planning.write` sozinho não lança.
- A aba Peças do Estoque mostra Em estoque, Reservadas e Livres, e o detalhe da peça mostra a origem do saldo e onde ela é usada (`PartUse`: dos produtos ativos, como os insumos das fichas vigentes, só a última versão publicada de cada um; se ela tem `output`, o produto fica de fora, mesmo que uma versão antiga fosse de kit). O domínio escolhe as versões pelos cabeçalhos, e só os corpos delas são lidos. A lista traz as peças ativas e as inativas com movimento na fábrica, mesmo com o saldo zerado, na ordem alfabética do português.
- A conta do detalhe: em estoque = produzidas + inventário e ajustes − usadas na montagem; livres = em estoque − reservadas; reservadas = reserva manual + separações em aberto. "Usadas na montagem" soma as separações e os lançamentos manuais de montagem (`assembly` e `assembleReserved`), líquidos dos estornos. "Inventário e ajustes" são os demais lançamentos manuais.
- O Planejamento perde o formulário "Movimentar peças" e a lista de movimentos; a capacidade de montagem continua igual. O filtro do histórico por até `SHEET_LINES` peças sai, porque o histórico passa a ser de uma peça só.

## Consequências

- Cada lançamento mora num só contexto e serializa pela conta da peça, o que dá 409 a quem perder a disputa pela última peça livre.
- Quem tem só o Estoque consulta o saldo das peças sem 403; quem lança precisa ser administrador (desde o 0017, também quem tem `stock.write`), e o Planejamento deixou de ter qualquer forma de lançar.
- O Estoque não depende da Produção: é a Produção que implementa a SPI `CompletedParts`, declarada na `stock-api`, e ela continua sem conhecer o Estoque além dessa `api`.
- Testes que protegem a decisão: `stockWritersAndAdministratorsMovePartsAndReadersSeeThem`, `legacyOrderRecoversPieceIdentityFromFrozenVersion` (OS antiga sem `partId` nas linhas), `aMoveAndASeparationCannotTakeTheLastFreePartTwice` (`@Races`, `[200, 409]`), `listsEveryActivePartAndThoseWithStock`, `partUsesKeepTheLatestVersionOfEachProduct`, `usedInKeepsOnlyTheLatestKitSheetOfActiveProducts`, o `ModuleGraphTest`, o `TableOwnershipTest` e a jornada `frontend/e2e/stock.spec.ts`.

## Justificativa na documentação

- [MariaDB: SELECT ... FOR UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update): a trava da linha vale até o fim da transação. Com o saldo e a separação no mesmo contexto, os dois decidem sob a mesma linha, `piece_account`.
- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): o consumidor só compila contra o que está na API publicada. O Planejamento lê o saldo por `PartStock`, da `stock-api`, sem alcançar as tabelas nem as regras do Estoque.
