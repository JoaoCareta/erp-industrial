# Plano: composição em camadas e custo calculado (matéria-prima → subproduto → peça → produto)

> **Registro.** Este plano já foi executado ou substituído, e os nomes de classe e de arquivo são os da época. O que o ERP faz hoje está no [mapa de comportamento](comportamento/), e as decisões que valem, nos [ADRs](adr/README.md); onde este texto disser outra coisa, valem eles.

> **Para quem executa:** use `superpowers:subagent-driven-development` ou `superpowers:executing-plans`, uma fase por vez. Os passos usam caixas (`- [ ]`). O cliente aprovou o modelo e as decisões tomadas em 07/12/2026. As quatro decisões que ficaram em aberto foram tomadas no mesmo dia (seção "Decisões da segunda rodada").

**Objetivo:** cada coisa é cadastrada uma vez, no nível em que existe, e o custo sobe sozinho de um nível para o outro. A matéria-prima é a única coisa que se compra e a única com preço próprio. Cada nível usa o de baixo:
- o subproduto é feito de matérias-primas;
- a peça, de subprodutos e/ou matérias-primas;
- o produto, de peças e, às vezes, de uma matéria-prima ou um subproduto direto.

Ao publicar o produto, o sistema já sabe o custo do kit, o material e o tempo por etapa que a OS vai usar. Antes de liberar a OS, ele avisa o que falta.

**Base:** branch `fix/volta-ao-10` (dcf9be1, 07/12/2026). O pedido nasceu do passo a passo da Engenharia (`output/passo-a-passo-engenharia/roteiro.md`). Ali apareceram dois problemas: a placa fica solta no fim da ficha do produto, e uma OS pode ser criada sem matéria-prima e sem nenhum aviso. O cliente aprovou o modelo em uma call no mesmo dia.

---

## O que o cliente aprovou (07/12/2026)

| Nível | É feito de | Quantidade informada | Custo |
|---|---|---|---|
| Matéria-prima | nada; é comprada | — | preço por unidade: o do lote de compra (valor ÷ quantidade) ou o digitado |
| Subproduto | só matérias-primas | por unidade do subproduto | Σ quantidade × preço + minutos das etapas dele × R$/hora |
| Peça | subprodutos e/ou matérias-primas | por peça | Σ quantidade × custo do insumo + minutos das etapas dela × R$/hora |
| Produto | peças e, às vezes, matéria-prima ou subproduto direto | por kit | Σ quantidade × custo da peça ou do item |

Quando o preço de uma matéria-prima muda, o custo de tudo que a usa muda junto, sem republicar nenhuma ficha.

### Exemplo (preços ilustrativos, só materiais)

| Item | Composição | Custo |
|---|---|---|
| Placa MDF crua 2,5 mm (matéria-prima) | compra a R$ 39,60 por PL | R$ 39,60 por PL |
| Tinta branca (matéria-prima) | compra a R$ 30,00 por L | R$ 30,00 por L |
| Placa branca pintada (subproduto) | 1 PL crua + 0,15 L de tinta | R$ 44,10 por PL |
| Chalé A Branca (peça) | 1/33 PL de placa pintada (33 por placa) | R$ 1,34 |
| Casinha Branca (peça) | 1/49 PL de placa pintada (49 por placa) | R$ 0,90 |
| Caixa (matéria-prima direta no produto) | compra a R$ 2,00 por CX | R$ 2,00 |
| **Vila Natalina 2 (produto)** | 1 Chalé + 2 Casinhas + 1 caixa | **R$ 5,14** |

Se a tinta sobe para R$ 40,00 por L, sem mexer em nenhuma ficha:
- a placa pintada vai para R$ 45,60;
- o Chalé, para R$ 1,38;
- a Casinha, para R$ 0,93;
- o kit, para R$ 5,24.

A mão de obra soma do mesmo jeito: os minutos de cada etapa × o R$/hora da etapa, contados no nível em que a etapa está.

### Decisões tomadas

1. **A peça tem ficha própria**, com insumos, etapas e corte. O produto só escolhe as peças e as quantidades. Uma peça é a mesma em qualquer produto.
2. **Item direto no produto continua permitido:** uma matéria-prima ou um subproduto pode entrar no produto ao lado das peças, como a caixa.
3. **O subproduto é feito só de matéria-prima.** Não existe subproduto dentro de subproduto (revisto em 19/12/2026: ele leva também outro subproduto, [ADR 0027](adr/0027-subproduto-de-subproduto.md)). Ele tem ao menos uma etapa, porque é a fábrica que o produz (ex.: Pintura).
4. **O preço da matéria-prima é o mais recente** entre o digitado e a última compra:
   - se o digitado é mais recente, vale ele;
   - se a compra é mais recente, vale o método escolhido (última compra ou média);
   - o preço pode ser digitado no cadastro da matéria-prima ou depois, em Compras.
5. **A mão de obra entra no custo** de cada nível que tem etapas: o subproduto e a peça. O produto soma as peças.
6. **O custo é sempre calculado, nunca digitado.** Ele usa as quantidades da versão publicada e o preço do dia. Vale também para o subproduto, cujo custo hoje é digitado na OS interna.

### Decisões da segunda rodada (07/12/2026)

1. **Falta de material na liberação** (Fase 5): as duas coisas. A liberação continua bloqueando, com aviso antes e com a mensagem dizendo o que falta. Se o usuário decidir seguir, a OS é liberada com o que há: reserva o disponível e fica com um aviso da falta.
2. **Baixa da placa** (Fases 5 e 7): pela placa inteira que sai da pilha a cada corte, que bate com o estoque físico. O exemplo abaixo mostra a diferença.
3. **Baixa automática** (Fase 7): cada insumo sai na etapa marcada na ficha (a placa no corte, a tinta na pintura), e o operador pode informar um ajuste opcional para sobra ou perda.
4. **Fichas que já existem** (Fase 4): conversão assistida pela tela.

**Exemplo: OS de 100 kits da Vila Natalina 2**

| Peça | Peças | Por placa | Placas (fração) | Placas (corte inteiro, 2 por corte) |
|---|---|---|---|---|
| Chalé A Branca | 100 | 33 | 3,03 | 2 cortes = 4 |
| Casinha Branca | 200 | 49 | 4,08 | 3 cortes = 6 |
| **Total** | | | **7,11** | **10** |

Com 6 placas pintadas em estoque, a OS avisa **"Faltam 4 PL de Placa branca pintada"**, contando por corte inteiro, e oferece **Criar OS de subproduto (4 PL)**.

---

## O que o código já tem e o que muda

Levantamento feito em 07/12/2026 na `fix/volta-ao-10`.

**Preço e custo**
- **Preço da matéria-prima.**
  - Vem das compras (`material_purchase`, valor ÷ quantidade), pela última compra ou pela média (`PurchaseMath.unitCosts`, `Purchase.kt:88-97`).
  - Sem compra, vale o "Custo do inventário inicial" digitado no Estoque (`stock_account.opening_cost`). Só o administrador altera esse valor, e só depois do primeiro lançamento (`MaterialLedgerService.kt:99-120`, `OpeningCost.tsx`).
  - Com compra, a compra sempre vence o valor digitado (`CostSimulation.prices`, `Simulation.kt:70-75`).
  - O cadastro da matéria-prima não tem campo de preço.
- **O custo só existe na simulação de Custos** (`CostServices.kt:82-93`). Ela soma os materiais da ficha publicada × preço e os minutos de cada etapa × o R$/hora da etapa. O R$/hora fica em `cost_stage_rate`, gravado pela própria simulação. Não há custo de peça nem de subproduto.
- **O custo do subproduto é digitado.** É uma estimativa na OS interna, com a origem (`InternalCostService.estimate`, `CostServices.kt:146-176`), e o custo real fecha na conferência. Na simulação, o subproduto usado como material fica sem preço, a menos que tenha custo do inventário inicial.

**Ficha**
- **A ficha é JSON**, em `draft.body` e `publication.body` (`V1__erp_baseline_tables.sql:41-75`). As duas tabelas apontam para `item(id)`, não só para o produto. Por isso a peça e o subproduto podem ter ficha nas **mesmas tabelas, sem migração**. O subproduto é um `item` do tipo `material` com `is_subproduct`.
- **A publicação é imutável** (ADR 0004, triggers em `V3`). A OS copia `materials`, `pieces` e `output` da versão (`OrderLifecycle.kt:52-74`).
- **Os outros contextos leem só o contrato `ProductionSheet`** (`EngineeringApi.kt`).
  - Ele traz `materials` por kit, `pieces(name, perKit, steps, partId?)`, `stageMinutes` e `output`.
  - Quem lê: Produção (OS, reserva e apontamento), Custos (simulação), Planejamento (só as peças) e Terceiros (só as peças).
  - **Se a publicação do produto calcular `materials` e `stageMinutes` a partir das peças, Produção, Custos e Planejamento não mudam.**
- **O Estoque lê o JSON direto** para separar matéria-prima de subproduto e montar a lista "Produtos pai". Ele usa `$.output.materialId` e `$.sheet.materials[*]` em `JdbcMaterialReferenceRepository.kt:71-109`.
- **Subproduto hoje:** é fabricado por um produto com `output` (`Sheet.kt:96-115`), que exige "Inclua uma peça". O ciclo é barrado em `Composition.requireAcyclic` (`Sheet.kt:122-135`).

**Estoque e OS**
- **Não há aviso de falta.**
  - `NewOrder.tsx` e `OrderMaterials.tsx` mostram só "Por kit" e "Necessário para a OS".
  - A liberação reserva tudo ou nada em `ReservableAccount.kt:17-26`. A recusa não diz qual material falta.
  - Não há MRP: o painel "Materiais a repor" usa o consumo real, não a ficha.
- **O apontamento aceita um único `consumption {materialId, quantity}`.** A única validação é "Material ausente na ficha da OS" (`Routing.kt:107-109`). A baixa sai da reserva, com teto (`JdbcReservations.kt:41-49`).

## Restrições globais

- **Só começa depois do merge da `fix/volta-ao-10`**, porque aquele plano proíbe mudança visível. Antes da Fase 1, esta branch (`feature/composicao-por-peca`) é rebaseada no master.
- **Um PR por fase**, cada uma com um comportamento visível próprio. Um commit por tarefa e auto merge com merge commit (memória `pr-com-auto-merge`).
- **Padrão 10/10 do `AGENTS.md`, sem exceção:**
  - teste antes do código;
  - recusa só no `domain`, com `@Tag("unit")` e 90% de mutação;
  - Kotlin até 250 linhas, front até 200;
  - `IN_CHUNK`, sem leitura dentro de laço;
  - toda rota nova com teste `@Tag("concurrency")`;
  - quantidade é `Quantity` e dinheiro é `Money`, com 2 casas;
  - nunca `!!`.
- **Migrações:** em `db/erp`, a partir da V6, seguindo as regras M1–M9 do ADR 0011. Dinheiro é `decimal(18,2)`. Esquema e cópia de dados vão em migrações separadas.
- **Arredondamento (ADR 0008):** a conta usa precisão cheia e arredonda só o que aparece na tela. Por isso o total pode diferir em centavos da soma das linhas mostradas, como já acontece na simulação.
- **Tudo no mesmo PR:**
  - `openapi.json` e `npm run api:types`;
  - `domain-json.txt` e `PortContractTest`;
  - `docs/comportamento/` do contexto tocado;
  - glossário;
  - os retratos (sistema, HTTP e telas);
  - `graphify update .`.
- **Corpos antigos continuam legíveis.** Versões publicadas e OS já criadas não mudam, e o `PublishedBodyTest` ganha o caso do formato antigo. Nenhum `publication.body` é reescrito.
- **Verificação:** os estágios do `verify.ps1` rodam um de cada vez. E2E e Operations rodam no painel de Terminal.

---

## Fase 0: levantamento no banco do cliente (só leitura, com permissão do usuário)

- [ ] **0.1** Contar no banco do cliente:
  - produtos com ficha publicada;
  - linhas de matéria-prima no nível do produto;
  - peças usadas em mais de um produto com etapas ou corte diferentes, que dimensionam a conversão;
  - produtos produtores (`output`);
  - OS abertas;
  - matérias-primas com compra, só com custo do inventário inicial e sem preço nenhum;
  - etapas sem R$/hora.
- [ ] **0.2** Guardar o resultado em `output/composicao-por-peca/levantamento.md`.

## Fase 1: preço da matéria-prima (Compras)

- [ ] **1.1 Domínio.**
  - Criar `MaterialPrice`: o preço digitado por unidade, com 2 casas (`moneyText` com `Caps.UNIT_PRICE`), mais a data e a hora.
  - `PurchaseMath.unitCosts` passa a receber os preços digitados e aplica a regra do mais recente:
    - digitado depois da última compra: vale o digitado, nos dois métodos;
    - compra depois do digitado: vale o método escolhido;
    - sem compra: vale o digitado;
    - empate: vale a compra.
  - Um teste unitário para cada caso.
- [ ] **1.2 Migrações.**
  - `V6__purchasing_add_material_price.sql` cria a tabela `material_price`:
    - colunas `unit_price decimal(18,2)` com check ≥ 0, `set_at datetime(6)` e o ator;
    - chave `(plant_id, material_id)`, com FK para a fábrica e para o item.
  - `V7__purchasing_copy_opening_cost.sql` copia `stock_account.opening_cost` com um `set_at` anterior a qualquer compra.
    - Assim, o resultado de hoje se mantém: a compra continua vencendo.
    - O PR informa a contagem esperada.
  - A coluna `opening_cost` deixa de ser lida. Ela só sai num release seguinte, com ADR (M5).
- [ ] **1.3 Rota.** `PUT /api/units/{plant}/purchases/prices/{materialId}`, com `purchases.write` e `purchases.data.prices`.
  - Repetir o valor gravado não grava nem audita.
  - A auditoria guarda o valor anterior.
  - A rota tem teste de concorrência.
  - A leitura do material em Compras devolve o **preço em uso** e a origem dele ("compra de 05/12" ou "digitado em 07/12").
- [ ] **1.4 Custos lê um preço só.**
  - O `CostingService` deixa de juntar `OpeningCosts`, porque `PurchasePrices.unitCosts` já devolve o preço em uso.
  - A porta `OpeningCosts` sai da `stock-api` e do `PortContractTest`.
- [ ] **1.5 Front.**
  - **Cadastro da matéria-prima** (Engenharia, painel Cadastros):
    - novo campo opcional **Preço por unidade (R$ por PL)**, gravado para a fábrica em uso logo depois de salvar o cadastro;
    - só aparece para quem tem `purchases.data.prices`;
    - o pacote `engineering` chama a rota de Compras pelo cliente HTTP compartilhado, porque os pacotes só importam `@erp/shared`.
  - **Compras:** na matéria-prima, **Preço em uso** com a origem e o botão **Alterar preço**.
  - **Estoque:** o bloco "Custo do inventário inicial" sai (`OpeningCost.tsx`). Quem vê custos passa a ver o preço em uso, só para leitura.
  - **Simulação:** a mensagem que manda informar o custo do inventário inicial no Estoque (`SimulationForm.tsx:52-53`) passa a apontar para o preço em Compras.
- [ ] **1.6 Fechamento.**
  - `docs/comportamento/{compras,estoque,custos}.md`;
  - glossário: Preço em uso;
  - retratos;
  - E2E `stock.spec.ts` ajustado e um E2E novo de preço em Compras.

## Fase 2: ficha do subproduto e cálculo do custo

- [ ] **2.1 Domínio `SubproductSheet`** (Engenharia), em arquivo próprio.
  - Conteúdo:
    - matérias-primas por unidade do subproduto: `{materialId, unitId, perUnit}`;
    - etapas, com os minutos por unidade.
  - Regras:
    - ao menos uma matéria-prima e uma etapa;
    - nenhuma matéria-prima repetida;
    - a unidade é a do cadastro;
    - um insumo que não é matéria-prima é recusado com "O subproduto é feito só de matéria-prima".
- [ ] **2.2 Gravação.** Usa `draft` e `publication` com `product_id` = id do subproduto e `body.kind = "subproduct"`.
  - Toda leitura que hoje supõe produto passa a filtrar o tipo, com um teste para cada:
    - `ProductionCatalog.products`;
    - `JdbcSheetRepository`;
    - `JdbcMaterialReferenceRepository`;
    - `mentions`.
  - Rascunho e publicação usam a trava `catalog_lock`, como o produto (`EngineeringServices.kt:171-195`), com teste de concorrência para cada rota nova.
- [ ] **2.3 Porta de composição** na `engineering-api`.
  - Ela devolve, em `IN_CHUNK`, a última ficha publicada de cada subproduto pedido. A partir da Fase 3, devolve também a de cada peça.
  - Entra no `PortContractTest`.
- [ ] **2.4 Domínio `CostRollup`** (Custos).
  - Recebe a composição, os preços em uso e o R$/hora das etapas.
  - Devolve o custo por unidade, com as linhas (insumo, quantidade, custo unitário e valor) e a mão de obra.
  - Calcula em precisão cheia e arredonda só na saída.
  - Um insumo sem preço ou uma etapa sem R$/hora deixa o custo indeterminado e entra na lista do que falta, nunca vale zero (como na simulação de hoje).
  - Testes unitários com o exemplo deste plano: a placa pintada custa R$ 44,10.
- [ ] **2.5 Rota** `GET /api/units/{plant}/costs/items/{id}`, com `costs.data.costs`.
  - Usa o mesmo método de preço da simulação (última compra ou média).
  - Vale também para o rascunho salvo, para ver o custo antes de publicar.
  - Entra no retrato HTTP com a contagem `q=`.
- [ ] **2.6 Front.**
  - A Engenharia ganha o seletor "Ficha de: Produto | Peça | Subproduto".
  - O editor do subproduto tem:
    - a lista de matérias-primas com a quantidade por unidade;
    - as etapas com os minutos;
    - o bloco **Custo por unidade**, só para quem vê custos.

## Fase 3: ficha da peça

- [ ] **3.1 Domínio `PartSheet`**, em arquivo próprio, porque o `Sheet.kt` está perto do teto.
  - Conteúdo:
    - etapas e minutos **por peça** em cada etapa;
    - parâmetros de corte (espessura, peças por placa e minutos por corte);
    - insumos `{materialId, unitId, perPiece, step?}`, cada um matéria-prima ou subproduto.
  - Regras:
    - ao menos uma etapa e um insumo;
    - nenhum insumo repetido;
    - a unidade é a do cadastro;
    - a placa do corte guarda as peças por placa e calcula a fração na hora da conta, para que 33 Chalés deem exatamente 1 placa, e não 0,999999;
    - os minutos de corte por peça são os minutos por corte ÷ (2 × peças por placa), como hoje;
    - "Consumido em" é uma etapa do roteiro: por padrão, a de corte para a placa e a primeira para os outros insumos.
- [ ] **3.2 Gravação, filtros e trava** como na 2.2, com `body.kind = "part"`. A peça não aparece em Nova OS.
- [ ] **3.3 Custo da peça.** O `CostRollup` sobe um nível:
  - o subproduto entra com o custo calculado na Fase 2;
  - a matéria-prima entra com o preço em uso.

  Teste: com os preços do exemplo, o Chalé custa R$ 1,34 e a Casinha, R$ 0,90.
- [ ] **3.4 Front.** O editor da peça reaproveita `PieceRouteFields` e ganha:
  - a lista de insumos, com "Consumido em";
  - o bloco **Custo por peça**.

  Etapas novas digitadas numa peça passam a ser opção nas outras (corrige um ponto do roteiro).

## Fase 4: produto feito de peças e itens diretos

- [ ] **4.1 Ficha do produto.** Ela tem dois tipos de linha:
  - peças `{partId, quantity}`;
  - itens diretos `{materialId, unitId, perKit}`, cada um matéria-prima ou subproduto. São as "Matérias-primas do produto" de hoje.

  Etapas, corte, minutos e insumos vêm da ficha publicada de cada peça.
- [ ] **4.2 A publicação congela as peças.** O `PublicationSnapshot` grava a versão e o conteúdo da ficha de cada peça e os itens diretos. Ele também **calcula**:
  - `materials` = itens diretos + Σ quantidade por kit × insumo por peça, somado por material. É o que Produção, Custos e Estoque já leem.
  - `stageMinutes` = Σ quantidade por kit × minutos por peça.

  O `ProductionSheet` não muda, e o ADR 0004 continua valendo. A peça não congela a ficha do subproduto: a OS reserva o subproduto já pronto, e o custo dele usa a última ficha publicada.
- [ ] **4.3 Recusas.**
  - Peça sem ficha publicada: "Publique a ficha da peça X antes de publicar o produto".
  - Peça inativa: recusa como hoje.
  - Produto sem peça e sem item direto: recusa.
- [ ] **4.4 Custo do produto.** O `CostRollup` sobe o último nível, sobre a versão publicada ou o rascunho salvo.
  - A simulação de Custos passa a usar o custo calculado do subproduto, que hoje fica sem preço.
  - Ela continua somando `materials` × preço e `stageMinutes` × R$/hora, o que dá o mesmo total que somar as peças.
  - Testes: R$ 5,14 no exemplo e R$ 5,24 com a tinta a R$ 40,00.
- [ ] **4.5 Produtos desatualizados.** Quando a ficha de uma peça é republicada, a tela lista os produtos cuja última versão usa a versão anterior dela, cada um com o botão **Publicar nova versão**.
- [ ] **4.6 Corpos antigos.** O formato antigo, com etapas na linha da peça e materiais no produto, continua sendo lido igual em `PublishedBodyTest`, `production.spec.ts` e no Planejamento laser.
- [ ] **4.7 Conversão assistida** (decisão 4). O produto no formato antigo ganha o botão "Converter para fichas de peça", que:
  - cria o rascunho da ficha de cada peça com as etapas e o corte da linha (minutos por peça = minutos por kit ÷ quantidade);
  - mostra lado a lado os roteiros diferentes da mesma peça em dois produtos, para o cliente escolher;
  - leva as matérias-primas do produto para "Distribuir nas peças ou manter como item direto".

  Nada é convertido sem clique.
- [ ] **4.8 Front.**
  - O editor do produto mostra as peças com as quantidades e os itens diretos.
  - Abaixo, três blocos só de leitura:
    - **Materiais do kit (calculado)**;
    - **Minutos por etapa (calculado)**;
    - **Custo do kit**, com uma linha por peça e por item direto.
  - O Planejamento laser lê o corte da peça congelado na versão.
- [ ] **4.9 Estoque.**
  - "Produtos pai" vira "Usado em": subproduto, peça e produto.
  - `JdbcMaterialReferenceRepository` passa a ler os insumos das fichas de peça e de subproduto.
  - O E2E `internal.spec.ts` é ajustado.
- [ ] **4.10 Documentação.**
  - ADR 0014: composição em camadas; a versão do produto congela as fichas das peças; o custo é calculado com o preço do dia; o preço em uso é o mais recente.
  - Glossário: Ficha do subproduto, Ficha da peça, Insumo, Item direto, Consumido em e Custo calculado.
  - Retratos.

## Fase 5: aviso de falta na OS (independente; pode vir antes ou em paralelo)

- [ ] **5.1 Recusa com o material.** O `ReservableAccount` passa a dizer o material e a falta, por exemplo: "Faltam 4 PL de Placa branca pintada para reservar". Teste unitário no Estoque.
- [ ] **5.2 Leitura do disponível.**
  - Nova porta na `stock-api`, `available(plant, materialIds)`, que devolve, em `IN_CHUNK`, o saldo livre de cada material (físico − reservado).
  - Entra no `PortContractTest`.
- [ ] **5.3 Regra no domínio da Produção:** `MaterialNeed.shortage(available)`, com teste unitário. Com a placa inteira (decisão 2), a necessidade conta por corte.
- [ ] **5.4 Rota de leitura da OS** com Necessário, Disponível e Falta. Entra no retrato HTTP com a contagem `q=`.
- [ ] **5.5 Front.**
  - `OrderMaterials` ganha as colunas Disponível e Falta.
  - A OS em rascunho ganha a faixa de alerta "Faltam materiais", com a lista.
  - O mesmo alerta aparece ao criar a OS.
- [ ] **5.5a Liberar mesmo assim** (decisão 1).
  - A liberação continua recusando quando falta material, com o que falta na mensagem.
  - O botão **Liberar mesmo assim** pede confirmação e repete a liberação com a escolha explícita, na mesma rota e com a mesma permissão.
  - Na mesma transação, reserva o disponível de cada material (o menor entre o necessário e o livre) e grava a falta na OS.
  - A OS mostra "Liberada com falta: …" enquanto a falta não for coberta.
  - Teste unitário da regra, teste de concorrência da liberação e E2E da OS liberada com falta.
- [ ] **5.6 Fechamento:** E2E da OS sem saldo, `docs/comportamento/producao.md` e retratos.

## Fase 6: OS de subproduto

- [ ] **6.1 OS de subproduto sem produto de mentira.**
  - `ProductionCatalog.products` passa a incluir os subprodutos com ficha publicada.
  - Para eles, `sheet()` devolve um `ProductionSheet` com:
    - uma peça só: o nome do subproduto, 1 por unidade e as etapas dele;
    - as matérias-primas como `materials`;
    - o próprio subproduto como `output`.
  - A Produção não muda.
  - **Risco a provar com teste:** a peça sem `partId` no Kanban, na separação e em Terceiros.
- [ ] **6.2 Estimativa de custo.**
  - A estimativa da OS de subproduto vem preenchida com o custo calculado, com a origem "Ficha do subproduto V*n*".
  - A conferência e o custo real continuam como hoje (`CostServices.kt:146-176`).
- [ ] **6.3 Atalho da falta.** Na OS do produto, a falta de subproduto (Fase 5) ganha o botão **Criar OS de subproduto**, já com a quantidade que falta.
- [ ] **6.4 Destino da produção.** O campo sai do editor do produto. As versões antigas com `output` continuam sendo lidas e produzindo.

## Fase 7: baixa automática no apontamento

- [ ] **7.1 Insumos na OS.**
  - A OS copia os insumos de cada peça, com a etapa "Consumido em": `OrderPiece` ganha `inputs`.
  - OS no formato antigo, sem `inputs`, continuam com o consumo manual.
- [ ] **7.2 Regra no domínio da Produção.**
  - Apontar N peças (feitas + perdidas) na etapa S consome Σ insumo × N de cada insumo marcado em S.
  - Com a placa inteira (decisão 2), a placa sai por corte apontado.
  - A baixa sai da reserva da OS, na mesma transação, pela porta de consumo que já tem teto.
  - Numa OS liberada com falta (decisão 1), o que passar da reserva sai do saldo livre; sem reserva nem saldo, o apontamento é recusado com o que falta.
  - Teste unitário e teste de concorrência.
- [ ] **7.3 Ajuste manual.** O campo "Material consumido" do `ReportForm` vira "Ajuste de material (sobra ou perda)", opcional.
- [ ] **7.4 Visões.**
  - A visão por setor continua sem material.
  - A OS mostra, separados, o consumo automático e os ajustes.

## Ordem sugerida e tamanho

| Ordem | Fase | Tamanho | Por quê |
|---|---|---|---|
| 1 | Fase 1: preço da matéria-prima | P | É a base de todo custo. Sozinha, já impede que a compra apague o preço digitado |
| 2 | Fase 2: subproduto e cálculo do custo | M | Primeiro nível do custo calculado |
| 3 | Fase 3: peça | M | Segundo nível; a peça passa a dizer o que consome |
| 4 | Fase 4: produto de peças | G | O núcleo do pedido; fecha o custo do kit |
| qualquer momento | Fase 5: aviso de falta | P | Independente; resolve logo o risco de criar OS sem matéria-prima e sem aviso |
| 5 | Fase 6: OS de subproduto | M | Depende das Fases 2 e 5 |
| 6 | Fase 7: baixa automática | M | Depende das Fases 3 e 4 |

## Testes que mudam

- **Preço:**
  - Kotlin: `StockTest`, `StockDomainTest`, `WorkbookCommercialTest`, `CostRulesTest` e `PortContractTest`. Sai a porta `OpeningCosts`; entram a porta de composição e a de disponível.
  - Front: `stock.test.tsx`, `industrial.test.tsx` e `domain-operations.test.ts`.
  - E2E: `stock.spec.ts` e `page-spacing.spec.ts`.
- **Ficha, OS e estoque (E2E):**
  - `production.spec.ts`: o `prepareVillage` publica materiais no produto; ganha a variante por peça e mantém a antiga como corpo legado;
  - `internal.spec.ts`;
  - `engineering.spec.ts`, por causa de "Matéria-prima do produto" e "Quantidade por produto";
  - `dashboard.spec.ts` e `dashboard-live.spec.ts`, cuja reserva vem dos materiais do produto.
- **Front da Engenharia:** `engineering-editor`, `engineering-draft`, `laser` e `domain-engineering`.
- **Contratos:**
  - `domain-json.txt`: Sheet, PieceLine, PublicationSnapshot, OrderPiece e os tipos novos;
  - `http-portrait.txt`;
  - `system-portrait.txt`.
