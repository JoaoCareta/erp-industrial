# Plano: o projeto volta ao 10/10 e o harness o mantém assim

> **Registro.** Este plano já foi executado ou substituído, e os nomes de classe e de arquivo são os da época. O que o ERP faz hoje está no [mapa de comportamento](comportamento/), e as decisões que valem, nos [ADRs](adr/README.md); onde este texto disser outra coisa, valem eles.

> **Para quem executa:** use `superpowers:subagent-driven-development` (recomendado) ou `superpowers:executing-plans`, tarefa por tarefa. Os passos usam caixas (`- [ ]`) para acompanhar o andamento.

**Objetivo:** levar todos os itens do [Padrão 10/10](../AGENTS.md) e todas as dimensões da análise de 07/12/2026 a 10. Ao mesmo tempo, mudar o harness para que os itens que hoje dependem de revisão (2, 3, 7 e 8) passem a ser conferidos por teste, de modo que a próxima entrega não volte a escorregar.

**Base:** análise do master de 07/12/2026 (a9e929e, depois dos PRs #41 e #42) e pedido do usuário no mesmo dia ("10/10 em todos os requisitos, com a mudança no harness para que continue assim após cada entrega").

**Ponto de partida:**

| Dimensão | Nota | Por que não é 10 |
|---|---|---|
| Arquitetura modular | 9,5 | Nenhum limite de tamanho para contrato (`production-api`) nem para módulo (`platform/access`) |
| Acoplamento | 8,5 | Contratos largos e sem limite de tamanho |
| DDD estratégico | 9 | Rótulos de tela e decisões em `application` misturam linguagem de tela com a do domínio |
| DDD tático | 7 | Cerca de 25 regras fora do domínio (item 2) |
| Clean Architecture | 8,5 | Regra em controller e repositório; rótulos em `application` |
| Clean code | 8 | Números mágicos, constantes duplicadas, cópias de helpers, KDoc órfão, um `eslint-disable` |
| Atomicidade | 9,5 | Duas baixas de saldo sem teto |
| Leituras e escala | 6,5 | N+1 e leituras sem limite (item 7) |
| Testes | 9,5 | `PUT` de setor sem teste de concorrência; regras de `application` testadas só por integração |
| Documentação | 9,5 | `PlantSector.productionStep` fora do `PortContractTest`; AGENTS.md diz que os itens 2, 3, 7 e 8 são manuais |
| Manutenção | 8,5 | Regra espalhada pelos serviços; um contrato com 270 linhas |
| Features novas | 8 | Custo fixo por PR alto e checklist manual longo |

## Restrições globais

- **Um PR só**, com um commit por tarefa (memórias `auditoria-pr-unica` e `pr-com-auto-merge`). Auto merge com merge commit. Se houver PR aberto na branch, esperar o merge antes.
- Branch `fix/volta-ao-10` a partir do master atualizado. Primeiro commit: este plano.
- **Cada commit fica verde.** As regras novas do harness (Fase 1) nascem com uma lista de casos conhecidos, `harness/known-deviations.txt`. Cada correção tira suas linhas da lista. A Fase 9 apaga o arquivo e a regra que o lê, e o PR só abre com a lista vazia. Essa lista nunca chega ao master.
- Teste antes do código. Nunca `!!`. Dinheiro é `Money` com duas casas. Nada de `NOSONAR` ou `eslint-disable`. Piso de 90% de linhas e branches por módulo e de 90% de mutação no domínio.
- **Nenhuma mudança de comportamento visível** além dos defeitos da Fase 2 e da ordem alfabética da Fase 7. O retrato HTTP só pode mudar em três pontos: os 500 que viram 409, a contagem de consultas (que nasce na Fase 1) e as rotas paginadas. Cada mudança no retrato é revisada no commit que a causa.
- Sem migração, salvo índice que o `EXPLAIN` da Fase 1 exigir. Ele entra no módulo dono e segue o ADR 0011.
- Os estágios do `verify.ps1` rodam um de cada vez. E2E e Operations rodam no painel de Terminal (JDK 25 lá).
- Execução por subagentes, no máximo 3 ao mesmo tempo, e nunca dois no mesmo módulo.
- Deploy é decisão do usuário, depois do merge.

---

## Fase 1: o harness passa a conferir o comportamento

Cada regra ganha um caso errado no `HarnessSelfTest` (ou em `test_code_rules.py`, ou num teste do ESLint) que prova que ela reprova. Cada regra é um commit.

### Item 7: leituras limitadas

- [ ] **1.1 Contador de consultas por rota.**
  - Nos testes de integração, um `DataSource` que conta os comandos SQL de cada requisição, por `RequestContextHolder`.
  - Para cada rota de lista e cada comando, a integração roda com 1 e com 20 registros do que a rota percorre. Se a contagem crescer com os dados, é N+1, e o teste reprova.
  - A contagem com 20 registros entra no `HttpPortraitTest`: qualquer consulta a mais aparece como diferença no retrato.
- [ ] **1.2 `EXPLAIN` automático.**
  - O `TableOwnershipTest` passa a marcar cada tabela como `GROWS` (cresce com o uso: movimentos, eventos, OS, vendas, compras, auditoria) ou `BOUNDED` (cadastros).
  - Durante a integração, cada `select` distinto passa por `EXPLAIN`. Reprova se der `type=ALL` numa tabela `GROWS`, ou se a leitura não tiver chave, `limit`, agregação ou `IN_CHUNK`.
  - Tabela nova sem marcação reprova.
- [ ] **1.3 Lote só com `IN_CHUNK`.** No `BoundariesTest`, proibir `chunked(<literal>)` e qualquer `const val *CHUNK*` fora do kernel.
- [ ] **1.4 Sem consulta dentro de laço.** No `BoundariesTest`, um método de `application` que chama uma porta de leitura dentro de `forEach`, `map` ou `for` reprova. A pegada de laço entra pelo bytecode (chamada a uma porta seguida de salto para trás), com o caso errado no `HarnessSelfTest`.

### Item 2: regra de negócio no domínio

- [ ] **1.5 Recusa nasce no domínio.** `ensure`, `ensureNoConflict` e `throw DomainError` só podem ser chamados em `domain`. Hoje há cerca de 30 chamadas em `application`, que entram na lista de casos conhecidos.
- [ ] **1.6 Complexidade baixa fora do domínio.**
  - Segunda configuração do detekt para `application` e `adapters`: `CyclomaticComplexMethod` com no máximo 3 e `ComplexCondition` com no máximo 2.
  - Um serviço que carrega, chama a regra e grava cabe nisso; um serviço que decide, não.
- [ ] **1.7 Repositório só lê colunas.** No `BoundariesTest`, um `RowMapper` ou lambda de `query` em `adapters/persistence` não pode ter `when` nem `if`, a não ser que o `if` só trate coluna nula.
- [ ] **1.8 Controller só converte e repassa.** Em `adapters/web`: sem comparação (`<`, `<=`, `in setOf`), sem aritmética e sem `if` além de conversão de nulo.

### Item 3: atomicidade

- [ ] **1.9 Baixa de saldo com teto.** Regra de texto no SQL: todo `update ... set x = x - ?` tem `where ... x >= ?`, e o resultado é conferido (contagem de linhas igual a 1).
- [ ] **1.10 Comando com teste de concorrência.** O `inventory.py` lista as rotas `POST`, `PUT` e `DELETE` e exige, para cada uma, um teste marcado `@Tag("concurrency")`. Rota nova sem esse teste reprova o Fast.

### Item 6: tipos do kernel

- [ ] **1.11 Dinheiro e fábrica tipados nos contratos.**
  - Em módulos `-api`, um parâmetro ou campo de dinheiro (`total`, `price`, `cost`, `amount`, `rate`, `value`) com tipo `String`, `BigDecimal`, `Long` ou `Double` reprova.
  - O `plantTravelsAsPlantId` passa a cobrir os tipos que representam uma fábrica (`PlantUnit`, `WorkUnit`) e o `Actor` inteiro: ele não pode chegar desmontado em `String`.
- [ ] **1.12 Texto de tela fora do back.** Literal com `R$`, `%` ou rótulo de tela (`" (Removido)"`, `"Concluído"`) em `domain` ou `application` reprova. Esse texto sai pelo `Shown`/`ValueJson` ou pelo front.

### Item 8: código limpo

- [ ] **1.13 `MagicNumber` também em `adapters/persistence`.** O detekt só aceita índices de coluna de 1 a 9.
- [ ] **1.14 Constante sem duplicata.** `test_code_rules.py` reprova:
  - `const val` com o mesmo nome em dois módulos;
  - `const val` cujo valor repete um do kernel (`IN_CHUNK`, `Caps.*`);
  - mensagem com teto escrito à mão (`"R$ 1 bilhão"`) em vez de vir do `Caps`.
- [ ] **1.15 Front.**
  - `no-magic-numbers`, aceitando 0, 1, -1 e 100;
  - `noInlineConfig: true` e `--report-unused-disable-directives`, para que nenhum `eslint-disable` volte a funcionar;
  - `no-restricted-syntax` contra `Intl.NumberFormat` com moeda ou porcentagem fora de `@erp/shared`;
  - aritmética de dinheiro (`BigInt`, `Math.round` sobre valor) só nos helpers de `@erp/shared`.
- [ ] **1.16 Tamanho dos contratos e módulos.**
  - O `ModuleGraphTest` passa a ler o `ncloc.py`. Um módulo `-api` acima de 250 linhas reprova.
  - Arquivo Kotlin acima de 250 linhas (contando como o lint do front conta) reprova.

### Documentação do harness

- [ ] **1.17** ADR 0013, "O harness confere o comportamento": por que cada regra existe e como pedir exceção (só com ADR novo).
- [ ] **1.18** AGENTS.md: o parágrafo "Os testes do harness pegam..." passa a dizer que todos os itens são conferidos por teste, cada um com o nome da regra. O checklist do template de PR encolhe para o que continua manual: nome do glossário e revisão da diferença nos retratos. A receita `docs/como-criar-feature.md` aponta para cada regra.
- [ ] **1.19 Revisão por IA no CI (comenta, não reprova).**
  - Um passo lê o diff com os 10 itens do padrão e comenta no PR o que nenhuma regra mecânica alcança, como nome ruim ou regra óbvia sem teste unitário.
  - Precisa de um segredo `ANTHROPIC_API_KEY` no repositório, que **o usuário cadastra**. Sem o segredo, o passo é pulado.

Ao fim da Fase 1, `harness/known-deviations.txt` contém todos os casos abaixo. As Fases 2 a 8 esvaziam essa lista.

---

## Fase 2: defeitos (primeiro, porque o usuário vê)

- [ ] **2.1 Equipe com nome repetido no mesmo setor dá 500.**
  - `TeamAdministrationService.createTeam`/`updateTeam` conferem o nome com o grupo travado e respondem 409.
  - O `ErrorHandler` trata `DuplicateKeyException` como 409 genérico, como rede de segurança.
  - Teste de integração e teste de concorrência (duas criações com o mesmo nome).
- [ ] **2.2 Id de perfil ou de equipe de outra fábrica dá 500 e revela que ele existe.**
  - Na criação, a busca pelo id é global. Um id que já existe em outra fábrica recebe a mesma resposta de uma repetição com conteúdo diferente (409, sem dizer onde).
  - Teste com duas fábricas.
- [ ] **2.3 `JdbcFinishedAccounts.cancelSale` e `inspectReturn` sem teto.** `where sale_reserved >= ?` e `where sold >= ?`, com conferência da contagem. Saldo insuficiente vira 409 em vez de 500. Teste de concorrência.

## Fase 3: leituras (item 7), da mais urgente para a menos urgente

As quatro primeiras crescem com o tempo e rodam com trava.

- [ ] **3.1 `MaterialLedgerService.ledger`:** a repetição passa a ser procurada pela chave (`request_id`), e o saldo vem de `sum` no SQL. Nada de carregar o extrato inteiro.
- [ ] **3.2 `OrderService.completedParts`:** só OS abertas, filtradas no SQL, e só as versões de ficha que elas usam (`IN_CHUNK`).
- [ ] **3.3 `PartMoveService`:** o saldo é calculado só da peça movida, não da fábrica inteira.
- [ ] **3.4 Integrantes da equipe:** as fichas dos integrantes saem numa consulta em lote, e não perto de 10 consultas por pessoa com o grupo travado.
- [ ] **3.5 `AdministrationQuery`:** equipes com setor e integrantes em 3 consultas no total, não 3 por equipe.
- [ ] **3.6 `JdbcProfiles.profiles`:** fim do N+1, com permissões em lote.
- [ ] **3.7 `SalesService.products`:** saldo de todos os produtos numa consulta com `group by`.
- [ ] **3.8 `SeparationServices.choices`:** filtro no SQL e `receivedKits` em lote.
- [ ] **3.9 `OutsourcingService`:**
  - linha 198: busca só os itens do envio (`IN_CHUNK`);
  - linha 159: fim do N+1 por OS.
- [ ] **3.10 `PurchaseService.unitCosts`:** último custo por item no SQL, com o filtro de fornecedor no `where`.
- [ ] **3.11 `JdbcSheetRepository.publishedProducts`:** só a versão vigente de cada produto.
- [ ] **3.12 Painel:** a soma do período é feita no SQL (`group by` dia e tipo), não em Kotlin.
- [ ] **3.13** O que mais o contador (1.1) e o `EXPLAIN` (1.2) acusarem, um commit por caso, com índice novo só onde o `EXPLAIN` pedir.

## Fase 4: regra no domínio (item 2)

Cada regra vira um método de agregado ou de tipo do `domain`, com teste `@Tag("unit")` escrito antes. O serviço passa a só carregar, chamar a regra e gravar.

- [ ] **4.1 Vendas:** o `SaleStatus` sai do `JdbcSales` (RowMapper) para `Sale.status(...)`.
- [ ] **4.2 Planejamento:**
  - `SeparationServices`: saldo restante, condição de separar e saldo livre;
  - `PlanningServices.balances`;
  - `Replenishment` ("precisa repor");
  - `PlanningController`: `basis` vira enum `Keyed`, e o `* 60` sai do controller.
- [ ] **4.3 Terceiros:** capacidade e destino do retorno (`OutsourcingService`).
- [ ] **4.4 Produção:** a conferência do recebimento (`ReceiptServices`).
- [ ] **4.5 Estoque:** `ProductionStockServices.correctOpening`.
- [ ] **4.6 Engenharia:**
  - `CatalogService.save` (unidade com estoque não muda);
  - `RouteSteps.sectorSteps`: o filtro de setor-etapa vai para o domínio.
- [ ] **4.7 Custos:** `ChannelServices` (preço base).
- [ ] **4.8 Compras e Painel:**
  - janela de datas do `PurchaseController`;
  - `DashboardControllers:126` passa a usar `ShiftQuery.visibleKinds` em vez de repetir a regra.
- [ ] **4.9 Acesso:**
  - `WorkContextQuery` (ações visíveis);
  - `PersonIdentity` (o que mudou e senha de administrador);
  - `AuthorizationService.requireUnprojected`;
  - `TeamAdministrationService:88`: `Sector.marked(...)` decide se a marcação mudou.
- [ ] **4.10** As demais chamadas de `ensure` em `application` que a regra 1.5 listar.

## Fase 5: tipos do kernel (item 6)

- [ ] **5.1** `PlantUnit.id` e `WorkUnit.id` passam a ser `PlantId`.
- [ ] **5.2** `SaleChannelRates` trafega as taxas como tipo do kernel (`Rate`/pontos-base com nome), não como `Long` cru.
- [ ] **5.3** `InternalCost` e `InternalCostGate.finalize` trafegam `Money`, não `String` nem `BigDecimal`.
- [ ] **5.4** `SheetService.publish` recebe o `Actor`.

## Fase 6: código limpo (item 8)

Back:

- [ ] **6.1** `ProductionRows.CHUNK` e os dois `chunked(250)` de custos passam a usar `IN_CHUNK`.
- [ ] **6.2** `MAX_OFFSET_MINUTES` fica num lugar só: na `planning-api`, usada pelo Painel.
- [ ] **6.3** As mensagens com teto passam a montar o valor a partir do `Caps`, e Compras e Terceiros usam `moneyText` em vez de refazer `isMoneyText` na mão.
- [ ] **6.4** Constantes `"allowed"`/`"denied"` e `Login.MIN`.
- [ ] **6.5** Os rótulos de tela que estão em `application` ("kit", "peça", "Concluído", " (Removido)") vão para o front ou para o `Shown`.
- [ ] **6.6** KDoc órfão em `OutsourcingService:84` e `Simulation.kt`: apagar, ou levar para a regra a que se refere.

Front:

- [ ] **6.7** Sai o `eslint-disable` do `EngineeringPage.tsx`. A dependência do efeito é corrigida, não silenciada.
- [ ] **6.8** O `2147483647` (7 lugares) vira uma constante em `@erp/shared`, e `10000` (pontos-base) ganha nome.
- [ ] **6.9** `currency`, `percent` e `portion` ficam só em `@erp/shared`. `costs` e `sales` importam de lá.
- [ ] **6.10** O teto de `asUnits` passa a ser `Caps.UNIT_PRICE` (R$ 1 bilhão), igual ao back.
- [ ] **6.11** Taxas, líquido e margem passam a vir calculados do back, e o front só mostra.

## Fase 7: testes e documentação (itens 9 e 10)

- [ ] **7.1** Teste de concorrência do `PUT` de setor e dos demais comandos que a regra 1.10 listar.
- [ ] **7.2** `PlantSector.productionStep` no `PortContractTest`.
- [ ] **7.3** A ordem das etapas usa `Collator` pt-BR, como a documentação promete ("Ácido" antes de "Brasagem"), com teste.
- [ ] **7.4** Glossário, mapa de comportamento (`docs/comportamento/`), `openapi.json` (rotas paginadas, 409 novos) e os três retratos atualizados, com a diferença revisada em cada commit.
- [ ] **7.5** Grafo do projeto atualizado (`graphify`).

## Fase 8: acoplamento e custo de manutenção

- [ ] **8.1 `production-api` abaixo de 250 linhas** (regra 1.16): o contrato é dividido pelo consumidor (o que o Estoque usa, o que o Painel usa), seguindo o ADR 0002.
- [ ] **8.2 `Permissions.kt` (335 linhas):** separado em um catálogo por contexto, dentro de `platform/access`. A divisão do módulo inteiro só acontece se a regra 1.16 exigir.
- [ ] **8.3 Custo fixo por feature:** um comando único, `verify.ps1 -Stage Portraits -Update`, regenera o mapa de comportamento, os três retratos, o inventário e o grafo. Quem implementa só revisa a diferença. A receita e o template de PR passam a citar esse comando.

## Fase 9: prova e PR

- [ ] **9.1** Apagar `harness/known-deviations.txt` e o código que o lê. O harness tem que passar sem lista nenhuma.
- [ ] **9.2** Os quatro estágios do `verify.ps1`, um de cada vez. E2E e Operations no painel de Terminal.
- [ ] **9.3** Mutação local nos módulos com domínio novo (Pitest e Stryker), com piso de 90%.
- [ ] **9.4** Nova análise manual dos 10 itens, com as notas da tabela do início, registrada em `docs/qa/volta-ao-10.md`. Qualquer nota abaixo de 10 volta para a fase correspondente, e **a regra que deixou passar ganha um caso no harness**.
- [ ] **9.5** Push, PR único com auto merge (merge commit), CI e Sonar verdes. Teste instável é reproduzido e corrigido no próprio PR.
- [ ] **9.6** Memória `roteiro-10-de-10-e-auditoria` atualizada. O deploy fica a critério do usuário.

## Como isso evita voltar aqui depois de cada entrega

| Item | Antes | Depois |
|---|---|---|
| 2. Regra no domínio | Checklist | `ensure` só no domínio (1.5), complexidade baixa fora dele (1.6), RowMapper e controller sem decisão (1.7, 1.8) |
| 3. Atomicidade | Checklist | Baixa com teto (1.9) e teste de concorrência obrigatório por comando (1.10) |
| 6. Tipos | Em parte | Dinheiro e fábrica tipados nos contratos (1.11), texto de tela fora do back (1.12) |
| 7. Leituras | Checklist | Contador de consultas no retrato (1.1), `EXPLAIN` (1.2), lote só com `IN_CHUNK` (1.3), sem consulta em laço (1.4) |
| 8. Código limpo | Lint e Sonar | `MagicNumber` em toda parte (1.13), sem constante duplicada (1.14), front sem `eslint-disable` e sem números soltos (1.15) |
| Acoplamento | Nada | Limite de tamanho de contrato e de arquivo (1.16) |
| O que sobra | Revisão humana | Revisão por IA comentando cada PR (1.19) e revisão da diferença nos retratos |

Regra de manutenção do próprio harness: **todo desvio achado em revisão depois deste PR vira um caso no `HarnessSelfTest` antes de ser corrigido.** Assim, cada escorregão só acontece uma vez.
