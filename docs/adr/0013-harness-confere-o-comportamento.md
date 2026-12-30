# 0013: o harness confere o comportamento

Data: 07/12/2026. Situação: aceita.

## Contexto

A análise de 07/12/2026 achou o projeto abaixo do [Padrão 10/10](../../AGENTS.md) justamente nos itens que dependiam de revisão: regra de negócio em `application`, controller e repositório (item 2), duas baixas de saldo sem teto (item 3), consultas por linha e leituras sem limite (item 7), números mágicos, constantes copiadas e um `eslint-disable` (item 8). Os testes de arquitetura conferiam onde o código mora (camadas, módulos, tabelas), e o checklist do PR pedia o resto. Cada entrega passava pelo checklist, e mesmo assim o projeto escorregava.

## Decisão

Todo item do padrão que dá para reconhecer no código vira uma regra que reprova, com o nome abaixo. Cada regra tem um caso errado que prova que ela reprova: no `HarnessSelfTest`, em `scripts/test_code_rules.py`, em `scripts/test_inventory.py`, em `frontend/tests/lint-rules.test.ts` ou na passada `detektLayersSelfTest`.

| Item | Regra | Onde |
|---|---|---|
| 1 | Cada contexto declara as operações que audita, num enum que implementa `AuditedOperation`: a chave gravada começa pelo nome do contexto, e nenhuma se repete, nem com as das correções (`Correction`) e as do Acesso (`AuditAction`) | `BoundariesTest.auditedKeysBelongToOneContext` |
| 2 | Recusa (`ensure`, `ensureNoConflict`, `throw DomainError`) só no `domain`, nunca em `application`, `api` ou `adapters`; a forma da entrada JSON fica nos conversores de `platform/web` | `BoundariesTest.refusalsAreBornInTheDomain` |
| 2 | Em `application`, nenhuma conta de saldo (físico − reservado, encomendado − recebido, também com prefixo ou sufixo no nome, `minus` por extenso ou soma seguida de subtração): a conta tem nome no domínio ou no tipo da `api` | `BoundariesTest.balancesAreCountedInTheDomain` |
| 2 | Só o `OrderProgress` monta a OS com o andamento (`OrderInWork`), e todo campo da `ProductionOrder` sai da linha que o repositório lê ([ADR 0041](0041-os-com-andamento-e-outro-tipo.md)) | `BoundariesTest.onlyOrderProgressBuildsTheOrderInWork`, `BoundariesTest.theOrderHasOnlyWhatItsRowKeeps` |
| 2 | Fora do domínio, método com complexidade até 3 e condição com até 2 termos | `detekt-layers.yml` (`detektLayers`) |
| 2 | `RowMapper` sem `when` nem `if`, salvo o `if` de coluna nula | `BoundariesTest.mappersOnlyReadColumns` |
| 2 | Controller sem comparação, aritmética nem `if` além de conversão de nulo | `BoundariesTest.controllersOnlyConvert` |
| 3 | `update ... set x = x - ?` tem `where ... x >= ?` e confere a contagem; nenhuma função do adaptador recebe delta com sinal, que somado tiraria saldo sem teto | `BoundariesTest.debitsHaveACeiling` |
| 3 | Toda rota `POST`, `PUT`, `PATCH` e `DELETE` tem teste `@Tag("concurrency")` com `@Races`, e o teste chama as rotas que declara de outra thread que a dele, a da corrida | `scripts/test_inventory.py` (`test_every_command_of_the_repository_races`) e `RaceRoutes` (`racesCallTheirRoutes`, `racesCountOnlyOtherThreads`), em toda a integração |
| 3 | Todo `PUT` de edição (o do caminho que também tem `DELETE`, ou o que leva `active`) leva `revision` no corpo; o que termina em `{requestId}` é um lançamento ([ADR 0043](0043-edicao-pela-revisao-da-tela.md)) | `scripts/inventory.py` (`editsCarryTheRevision`) |
| 3 | As transações travam as tabelas na mesma ordem; numa tabela, as linhas travam num comando só, com `order by`, ou uma por vez em ordem crescente (ADR 0010). O que fica de fora está nas listas do `LockOrder`, com o motivo | `LockOrder` (`commandsNeverLockInOppositeOrders`, `keysOfATableAreLockedInOrder`, `manyRowsAreLockedInOrder`), em toda a integração; os casos errados estão no `LockOrderTest` |
| 6 | Dinheiro nos contratos (campo, parâmetro e retorno), nas respostas de `application` e nos tipos do `domain` é `Money` (fica de fora o corpo de requisição, texto digitado que o `moneyText` valida); fábrica é `PlantId`, e o `Actor` não chega desmontado | `BoundariesTest.moneyTravelsTypedInContracts`, `plantTravelsAsPlantId` |
| 6 | Nos contratos (`-api`), decimal viaja tipado: nenhum `BigDecimal` (campo, parâmetro, retorno e dentro de genérico, como `Map<UUID, BigDecimal>`) e nenhuma quantidade (`quantity`, `physical`, `available`, `perKit`, `stock`...) em `String`; quantidade, minutos inclusive, é `Quantity`, e custo unitário é `UnitCost` | `BoundariesTest.decimalsTravelTypedInContracts` |
| 6 | `R$`, `%`, rótulo e caminho de tela (` › `) e lista juntada com `", "` fora de `domain` e `application` (o rótulo de campo é `Shown.Label`; o resumo de acesso, `Shown.Reach` e `Shown.Granted`) | `BoundariesTest.screenTextStaysOutOfTheBack` |
| 6 | Arredondar a centavos, ou dividir ao inteiro com zero casas e meio para cima (centavos de uma parte em pontos-base), só no kernel (`Money.of`, `roundedToCents`, `dividedToCents`, `dividedToNearest`) | `BoundariesTest.moneyIsRoundedInTheKernel` |
| 7 | Nenhuma requisição repete a mesma leitura mais de duas vezes (consulta por linha) | `QueryChecks` (`noQueryPerRow`), em toda a integração |
| 7 | Quantos comandos SQL cada rota executa | `HttpPortraitTest` (`q=` no retrato) |
| 7 | Nenhum `select` lê por inteiro uma tabela `GROWS`: nem a varredura, nem o índice inteiro sem `limit`, nem a chave usada só até a fábrica ou o grupo, a não ser que um índice atenda mais que isso | `QueryChecks` (`readsUseAKey`) e `TableOwnershipTest.everyTableDeclaresItsGrowth` |
| 7 | Lote só com `IN_CHUNK`; nenhuma leitura dentro de laço, com qualquer número de linhas: a porta de leitura em `application` (gravação é o nome que começa com o verbo inteiro: `reserve` grava, `reserved` lê) e a leitura do `JdbcTemplate` ou o `one` nos `adapters`. O laço sobre os lotes de um `chunked` lê um lote por volta e fica de fora | `BoundariesTest.batchesUseInChunk`, `noQueryInALoop` |
| 8 | `MagicNumber` também em `adapters/persistence` (só índices de coluna de 1 a 9) | `detekt-layers.yml` |
| 8 | Número de dois dígitos ou mais, ou de um `interval`, dentro do SQL vai como parâmetro ou constante com nome | `BoundariesTest.sqlNumbersHaveNames` |
| 8 | Nenhum `Suppress` cala o detekt ou o ktlint, no código e nos testes, nem com `"all"` | `BoundariesTest.lintIsNeverSilenced` |
| 8 | Nenhum comentário cala o SonarCloud em arquivo rastreado que ele analisa (código, scripts, configuração) | `scripts/test_code_rules.py` (`test_sonar_is_never_silenced`) |
| 8 | Constante com o mesmo nome em dois módulos, que repete um teto do kernel (abaixo de um milhão, o comprimento com outro nome, como `SUPPLIER_LENGTH` contra `NAME`), ou o mesmo número com o mesmo conceito no nome em dois módulos; teto escrito à mão numa mensagem | `scripts/test_code_rules.py` (`test_constants_have_one_home_and_reuse_the_kernel`, `test_caps_in_messages_come_from_the_kernel`) |
| 8 | Front: número solto (salvo 0, 1, -1 e 100), dinheiro formatado ou calculado fora de `@erp/shared` (soma, desconto, `toFixed`, `"R$ " +` e percentual à mão), e nenhum comentário cala regra (`noInlineConfig`) | `frontend/eslint.config.js` |
| 1 | A chave estrangeira e o gatilho só alcançam a tabela de outro contexto com o motivo escrito no ADR 0006 | `TableOwnershipTest.keysAndTriggersCrossOnlyWhereDeclared` |
| 1 | O `-api` só guarda o que outro contexto importa ou alcança por um tipo que importa, e o fato também (ADR 0025 e ADR 0047) | `ModuleGraphTest.contractsHoldOnlyWhatOthersUse` |
| 1 | O método de uma interface do `-api` é chamado por outro contexto (ADR 0047) | `BoundariesTest.contractMethodsServeOtherContexts` |
| 1 | O `-api` com mais de 200 linhas de código não serve a mais de um contexto: divide-se por consumidor, e a falha diz os tipos que só um usa (ADR 0047) | `ModuleGraphTest.wideContractsSplitByConsumer` |
| 8 | Módulo `-api` e arquivo Kotlin com até 250 linhas de código | `ModuleGraphTest.contractsAndFilesStaySmall` |
| 8 | Fora do kernel, nada de `throw DomainError.NotFound`, `Conflict` ou `Forbidden` (os atalhos `notFound`, `conflict` e `forbidden` já lançam) nem de `stripTrailingZeros().toPlainString()` (é o `plain()`) | `BoundariesTest.kernelHelpersAreReused` |
| 10 | O comentário de documentação fica colado na declaração que descreve, no código e nos testes: seguido de linha em branco ou de outro comentário de documentação, reprova. Também reprova o que ficou na declaração errada, quando o texto prova que é da seguinte, sem comentário: a constante que ele cita, a palavra dele nos comentários de dentro dela, ou o controller depois do corpo do pedido. No front, reprova o que não tem declaração logo abaixo | `BoundariesTest.docsSitOnTheirDeclaration` (`StrayDocs`) e `scripts/test_code_rules.py` (`test_front_docs_sit_on_their_declaration`) |
| 10 | O comentário do código de produção explica a regra e não cita o código do achado, a decisão numerada de um plano nem a seção de uma auditoria: quem lê não tem a lista. Também não leva a data de uma decisão, de um pedido ou de uma validação, que fica no ADR. ADR, documento e teste podem citar; a migração fica fora, porque a publicada não muda | `scripts/test_code_rules.py` (`test_comments_explain_the_rule_and_not_the_finding` e `test_comments_leave_the_date_of_the_decision_to_the_adr`) |
| 9 | Nenhum teste some, é pulado ou falha, e o que passa está no inventário. O que só roda com uma variável de ambiente está em `ON_DEMAND`, pelo nome | `scripts/inventory.py --check` |
| 10 | Toda resposta que os testes de integração recebem é a do `openapi.json`: status documentado, campos obrigatórios, tipo, enum e nulo do esquema, e nenhum campo a mais. Palavra de esquema que o harness não conhece reprova | `ResponseContract`, em toda a integração; os casos errados estão no `ResponseContractTest` |
| 10 | O limite de cada texto digitado é o mesmo no domínio, na coluna do banco e no `maxLength` do contrato. Coluna ou texto de pedido fora da tabela do teste reprova; o que não é texto livre está nela com o motivo, e a largura diferente, com o número | `TextLimitsTest` |
| 10 | A tela não escreve limite de texto: ele vem de `textLimits`, comparado com o `maxLength` do contrato | ESLint `no-restricted-syntax` e `frontend/tests/text-limits.test.ts` |
| 10 | O tipo do que a API devolve ao front sai de `components["schemas"]`, gerado do contrato | `contract/types` (`frontend/contract-types.mjs`), que também reprova a leitura sem o tipo e a conversão `as` sobre a chamada |

O que nenhuma regra alcança (nome ruim, regra óbvia sem teste unitário) fica com a revisão por IA no CI, que comenta o PR e não reprova, e com a revisão humana da diferença nos retratos.

Não há lista de exceções. Uma regra que atrapalha uma feature é revista por um ADR novo, que muda a regra para todos; nunca por um caso aceito em silêncio.

## Consequências

- O checklist do PR encolhe para o que continua manual: o nome no glossário e a diferença nos retratos.
- A integração fica mais lenta: cada `select` distinto passa uma vez pelo `EXPLAIN`, e o `DataSource` dos testes conta cada comando.
- Regra de texto erra para os dois lados. Um falso positivo se resolve mudando a regra (com o caso no `HarnessSelfTest`), não o código para escapar dela.
- O `noQueryPerRow` só vê a repetição quando a requisição tem mais linhas que o teto. A consulta por linha com uma ou duas linhas fica com o `noQueryInALoop`, que lê o laço no bytecode do serviço e do repositório e não depende dos dados. Uma regra que comparasse a mesma rota entre requisições (uma leitura contra duas) foi medida na integração em 07/12/2026 e descartada: os 31 casos que ela acusou eram a autoridade de duas contas na mesma requisição (quem age e a pessoa editada), não linhas. Escapa das duas a leitura por elemento feita por outra classe chamada dentro do laço. (A baixa escrita como soma de um valor negativo, o outro ponto cego da mesma revisão, o `debitsHaveACeiling` passou a reprovar.)
- O `ResponseContract` só confere o valor que veio: o campo opcional que o servidor deixou de mandar e o item da lista que só veio vazia passam. O campo que sempre vem precisa estar em `required`.
- O `readsUseAKey` olhava os índices possíveis (`possible_keys`) e deixou passar a leitura da quinzena, que não tinha índice pela data: a chave primária começa pela fábrica, então era possível, e o banco a usava para ler todas as conferências dela. Desde 30/12/2026 a regra olha a chave **usada** e quanto dela (`used_key_parts`): só a fábrica é a fábrica inteira, e só o grupo, ou os dois, também.
- A base de teste é pequena, e nela o plano sozinho engana: com poucas linhas, o banco lê a fábrica inteira mesmo com o índice certo, e o plano da quinzena é o mesmo com e sem ele. Por isso a leitura larga só passa se o rastro do otimizador (`optimizer_trace`) mostrar um índice que atende mais que a fábrica e o grupo: uma faixa, uma igualdade com outra tabela que também é atendida, ou o salto por grupo do `group by`. O rastro é da mesma execução, e o que ele diz disso não depende do número de linhas. O `EXPLAIN` roda com `materialization=off` na sessão: com ela, em tabela pequena, o banco copia a subconsulta inteira em vez de a ler por linha, e a cópia parece varredura.
- As duas regras veem o comando pelo começo do texto. A leitura com limite de tempo (`set statement max_statement_time=... for select`), com comentário antes, entre parênteses ou com `with` conta como qualquer outra; o comando que não começa como leitura nem como gravação reprova, em vez de passar sem conferência (`HarnessSelfTest.everyReadIsSeenWhateverComesBeforeIt`).
- O rastro também liga o apelido do plano à tabela. A leitura larga de um apelido que ele não liga a nenhuma reprova com "apelido sem tabela": a regra não a julga, e calar deixaria passar uma tabela que cresce.
- Medido na integração em 30/12/2026, sobre os 555 `select` das requisições: exigir a chave usada, sem mais nada, reprovaria 28, quase todos por a tabela ser pequena. Encarecer a varredura na sessão (`optimizer_scan_setup_cost`) deixa 5 e não pega a quinzena, que não é varredura. Trocar a estatística pela de uma fábrica com anos de uso não muda a estimativa: o banco a limita às linhas que a tabela tem. Com o rastro ficaram 5 leituras, todas de fato sobre a história inteira, corrigidas no mesmo commit.
- O `readsUseAKey` não vê:
  - quanto cresce o que o índice atende: a leitura de todos os movimentos de um material, pela chave dele, passa;
  - a tabela que cresce lida pela chave a partir de um cadastro inteiro: cada busca é curta, e são tantas quanto o cadastro;
  - o que o banco lê antes de um `limit`, na leitura por chave: o filtro ou a ordem sem índice percorre a fábrica até juntar as linhas pedidas. É assim de propósito na busca digitada, no período e no terceiro das listas; as que uma tela abre com a situação já escolhida (as OS liberadas e os lotes em aberto) o `ReadsStayFlatTest` mede;
  - a subconsulta que a produção copia inteira: a regra roda com `materialization=off`, e a produção não;
  - a lista `in (...)` com 1000 valores ou mais, que o banco troca por uma subconsulta: o plano muda com o tamanho da lista, e a regra vê a do teste. Quem a evita é o `IN_CHUNK`, conferido pelo `batchesUseInChunk`;
  - o plano que muda com a estatística: com muitos pares num `in`, o banco pode ler o começo da chave (a OS inteira) no lugar dela toda. O `stageNames` parte da lista pedida (`json_table` com `straight_join`) e não depende disso;
  - o comando sem tabela no plano: com um valor que o banco já sabe não existir ("Impossible WHERE"), ele não planeja leitura nenhuma, e cada `select` só é conferido uma vez, com os parâmetros de uma das requisições.

  Quem mede as linhas lidas é o `ReadsStayFlatTest`, nas rotas dele.

## Justificativa na documentação

- [ArchUnit](https://www.archunit.org/userguide/html/000_Index.html): confere a arquitetura lendo o bytecode, em qualquer framework de teste comum de Java. É a base do `BoundariesTest`.
- [MariaDB: EXPLAIN](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/explain): o tipo `ALL` é a varredura da tabela inteira, ruim em tabela grande, `index`, a do índice inteiro, e `key` é a chave usada, que pode ser só o começo dela. `possible_keys` lista os índices possíveis, e por isso não prova que a leitura é curta.
- [MariaDB: EXPLAIN FORMAT=JSON](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/explain-format-json): `used_key_parts` traz as colunas da chave que a leitura usou, e `table_name`, o nome ou o apelido da tabela.
- [MariaDB: rastro do otimizador](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizer/optimizer-trace/optimizer-trace-guide): `ref_optimizer_key_uses` lista as igualdades que cada índice atende, e `range_scan_alternatives`, as faixas, com as colunas. O `EXPLAIN` também deixa rastro, e `MISSING_BYTES_BEYOND_MAX_MEM_SIZE` diz se ele foi cortado.
- [detekt: MagicNumber](https://detekt.dev/docs/rules/style/): acusa número solto e pede uma constante com nome claro, que é a regra do item 8.
- [ESLint: noInlineConfig](https://eslint.org/docs/latest/use/configure/rules): desliga todo comentário que muda regra dentro do arquivo. A página diz que calar uma regra no código não deve ser a solução padrão.
