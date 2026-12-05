# Estranhezas encontradas no mapa de comportamento (04/12/2026)

São 42 itens marcados como `**estranho:**` em `docs/comportamento/`, todos conferidos no código: 35 confirmados, 7 parciais e nenhum errado. Nenhum é corrigido no PR da modularização, que só move código. O que for aprovado vai para um PR de correções próprio, que deve entrar **antes** da captura dos retratos (Fase 0), para que a linha de base já tenha as correções.

As colunas são: **#**; **o que acontece**, em palavras de quem usa; **onde**; **risco**; **proposta**.

## A. Já decidido: fica como está (6)

| # | O que acontece | Onde | Decisão registrada |
|---|---|---|---|
| A1 | Todo administrador pode tudo, inclusive tornar outra pessoa administradora. As chaves `admin.teams`, `admin.grants` e `admin.delegate` existem no catálogo, mas nada as confere. | `Permissions.kt:122-125` | ADR 0003:13 ("Administrador alcança tudo"). Proposta: registrar no ADR que essas três chaves são só rótulos. |
| A2 | A consulta do saldo de um material autoriza dentro do método, não pela anotação. Para o usuário, nada muda. | `StockController.kt:57-65` | AGENTS.md:17 aceita as duas formas, e o `BoundariesTest` confere. |
| A3 | Na conta legada, quem vê Custos vê o custo da OS de intermediário, mesmo sem acesso a Ordens. | `CostControllers.kt:181-184` | Comentário no código. A regra vale só para contas legadas, que serão migradas. |
| A4 | Gravações de Terceiros exigem todos os campos do módulo. A tela já esconde os formulários de quem não os tem, porque usa a mesma régua. | `OutsourcingController.kt:87-112` | ADR 0003:23. O mapa exagerava; falta só um teste de `outsourcing.write.unit`. |
| A5 | Dois testes chamam uma rota de suspensão que não existe e esperam 404. | `JourneyTest.kt:65,127` | Os testes provam que a rota antiga foi removida. Proposta: comentar isso no teste. |
| A6 | Excluir pessoa, equipe e perfil manda a revisão no corpo do `DELETE`. Funciona hoje, mas um proxy no caminho poderia descartar o corpo. | `UserAdministrationController.kt:71-99` | Não está registrado. Proposta: manter e documentar no `openapi.json`. |

## B. Defeito claro: proposta de corrigir (23)

### Impacto médio

| # | O que acontece | Onde | Correção mínima |
|---|---|---|---|
| B1 | No histórico de acessos, quem foi barrado na entrada aparece como "Entrou no ERP: Negado", e negativas de outras chaves aparecem cruas ("admin.open"). Atrapalha investigar acessos. | `history.ts:23,38` | Rótulo "Tentou entrar no ERP"; chaves sem rótulo usam o nome do catálogo. |
| B2 | Para escolher qual conferência corrigir, a pessoa vê códigos do tipo "3f2a…·10 kits" em vez de data e conferente. | `KitRecount.tsx:59`, `IntermediateReceipt.tsx:94` | Mostrar data e hora, conferente e quantidade. |
| B3 | Um conferente com "Corrigir conferência" num setor, ou sem ver custos e pessoas em Ordens, vê o botão de correção, mas ele falha ao gravar. Atinge contas com perfil que não são administradoras. | `ProductionControllers.kt:218-246`, `OrderDetail.tsx:100` | Anunciar `orders.correct.unit`, como já existe `outsourcing.write.unit`, e usar essa ação na tela. |

### Impacto baixo: dado ou cálculo

| # | O que acontece | Onde | Correção mínima |
|---|---|---|---|
| B4 | A reposição usa sempre o horário de São Paulo. Numa fábrica em outro fuso, lançamentos perto da meia-noite caem no dia errado. Já é o defeito F12 do plano de arquitetura alvo. | `PlanningController.kt:51,116` | Usar o fuso da fábrica, como faz o Painel. |
| B5 | O sinal "sistema pronto" do deploy aceita um módulo do banco com uma migração que falhou. | `Readiness.kt:24,35` | Exigir também que nenhuma migração tenha falhado, e ajustar o teste para 503. |
| B6 | Dá para gravar um estorno ou uma correção com um motivo feito só de caracteres invisíveis, que aparece vazio no histórico. | `Values.kt:27-30` | `Reason.of` passa a usar `Text.clean`. |
| B7 | No resumo de Compras, o filtro de fornecedor é sensível a espaço sobrando e é pedido a cada letra. Lista e resumo podem mostrar resultados diferentes para a mesma busca. | `PurchaseService.kt:93`, `PurchasesPage.tsx:110` | `Search.of` no servidor e o mesmo atraso da lista na tela. |
| B8 | Informar o custo de um material inexistente pede para "registrar o inventário antes" em vez de dizer que o material não existe. Pela tela isso não acontece. | `MaterialLedgerService.kt:105` | Responder 404 "Material ausente" antes. |

### Impacto baixo: tela e texto

| # | O que acontece | Onde | Correção mínima |
|---|---|---|---|
| B9 | Em Compras, "Último preço" e "Custo médio" aparecem como `14.00`, sem R$, ao lado de "Gasto: R$ 240,00". Contraria o ADR 0008. | `PurchasesPage.tsx:120` | `money(s.last)` e `money(s.average)`. |
| B10 | No cartão do Kanban, o dinheiro sai sem separador de milhar ("R$ 1234,50"), diferente das outras telas. | `ValueJson.kt:48` | Formatar pt-BR (`#,##0.00`). |
| B11 | O campo "Material do resumo" filtra também a lista de compras. O comportamento está certo; o rótulo engana. | `PurchasesPage.tsx:56` | Renomear para "Material". |
| B12 | A quarta aba aberta do Painel para de se atualizar sem avisar. | `useDashboardChanges.ts:26` | Mostrar "Atualização pausada: painel aberto em telas demais". |
| B13 | Um funcionário legado sem nenhum setor vê o item "Equipe" e, ao clicar, encontra uma tela vazia. | `menu.ts:11` | Esconder o item quando não houver setor. |
| B14 | A lista de pessoas é em ordem de nome, mas os botões dizem "Mais antigos" e "Mais recentes". | `usePagedRead.tsx:26` | Rótulos "Anteriores" e "Próximos" nessa lista. |
| B15 | Excluir um setor que ainda é usado por regra pessoal ou função mostra "Os dados mudaram…", sem dizer o motivo. | `Sectors.tsx:29`, `JdbcTeams.kt:92` | Mensagem "Setor em uso", e tirar o `revision: 0` do corpo. |
| B16 | A confirmação de excluir perfil fala em "acessos concedidos por esta equipe". | `DeleteConfirmation.tsx:30` | Texto próprio para perfil. |
| B17 | Os nomes de equipe e de perfil aceitam 64 letras na tela, mas o sistema aceita 128. | `TeamEditor.tsx:86`, `Profiles.tsx:81` | `maxLength={128}`. |
| B18 | Na Engenharia, a foto não encontrada responde com uma mensagem que fala em "estoque". Só acontece por erro de integração. | `EngineeringServices.kt:104` | Mensagem neutra, "Cadastro ausente". |

### Só contrato e documentação técnica

| # | O que acontece | Onde | Correção mínima |
|---|---|---|---|
| B19 | `/api/me/context` não declara 401 no `openapi.json`. | `openapi.json:1938` | Acrescentar 401. |
| B20 | A rota da equipe do setor declara 400, 404 e 409, que nunca acontecem. | `openapi.json:1319` | Deixar 200, 401 e 403. |
| B21 | `/api/ready` declara 400 a 409, mas só responde 200 ou 503. | `openapi.json:1213` | Deixar 200 e 503. |
| B22 | `/api/ready/detail` declara 400, 404 e 409. | `openapi.json:1273` | Deixar 200 e 401. |
| B23 | O lote de Terceiros manda o mesmo saldo duas vezes (`remaining` e `withPartner`). | `OutsourcingService.kt:133` | Remover `remaining` do contrato. |

## C. Precisa da sua decisão (13)

| # | O que acontece | Pergunta |
|---|---|---|
| C1 | A antiga tela de conceder e revogar ação por pessoa ainda existe no programa, mas ninguém consegue abri-la: todo administrador cai no cadastro de pessoas e equipes. | As concessões operacionais legadas ainda precisam ser editáveis? Se não, removemos a tela e a rota. |
| C2 | "Apontar em Ordens de produção" (`orders.report`) aparece no cadastro de perfil, mas o apontamento só existe no Kanban, então a permissão não muda nada na tela. | Fica só para a API ou sai do catálogo? |
| C3 | "Ver pessoas" em Compras, Planejamento e Terceiros não esconde nada, porque essas telas não mostram autor. Em Compras e Terceiros, desligar a opção ainda tira o direito de gravar. | Essas telas passam a mostrar quem lançou, ou o campo sai do catálogo desses módulos? |
| C4 | A peça enviada ao terceiro sem material de mesmo nome no catálogo volta registrada no lote, mas não entra no estoque, e ninguém é avisado. É proposital no código. | Bloquear o envio, ou devolver com um aviso "estas peças não entraram no estoque"? |
| C5 | Quem só simula custo grava a taxa R$/hora da fábrica, que aparece preenchida para todos. Não muda vendas nem o custo das OS. | A taxa por hora é configuração da gestão (exigir `costs.write`) ou quem simula pode atualizá-la? |
| C6 | Existe a correção da estimativa de custo da OS, só para administrador, mas não há botão: hoje só dá para corrigir pela API. | O administrador precisa desse botão, ou fica como recurso de suporte? (O teste do 403 entra de qualquer jeito.) |
| C7 | O mesmo vale para a correção do inventário inicial de kits em Vendas: existe, mas não tem botão. | Botão "Corrigir inventário inicial" para o administrador? |
| C8 | Pela tela, a venda sempre sai de um canal cadastrado. Pela API, aceita um canal inventado ou desabilitado, sem preço de referência. | Ainda existe venda fora dos canais cadastrados? Se não, `channelId` passa a ser obrigatório. |
| C9 | Mudar o preço base ou o R$/hora não publica fato, ao contrário da regra do glossário. Hoje nenhuma tela que se atualiza sozinha mostra esses valores. | Criar os fatos `BasePriceChanged` e `StageRatesChanged`, ou registrar a exceção no glossário? |
| C10 | A correção do inventário de kits publica o mesmo fato da abertura, com o saldo novo e não com a diferença. Hoje ninguém lê esse número. | Fato próprio para a correção, com antes e depois, ou registrar que `kits` é o saldo vigente? |
| C11 | O rascunho da ficha é gravado no servidor, mas some da tela ao recarregar, e os rascunhos esquecidos se acumulam no banco. | O rascunho deve sobreviver a recarregar a página (precisa de rota de leitura), ou deixa de ser gravado antes de publicar? |
| C12 | A6 em aberto: revisão no corpo do `DELETE`. | Manter e documentar, ou passar para `?revision=` ou `If-Match`? |
| C13 | A1 em aberto: as chaves `admin.teams`, `admin.grants` e `admin.delegate`. | Remover do catálogo ou deixar como rótulos documentados? |

Detalhe e evidência de cada item: o relatório completo da conferência, por item, está nos arquivos de `docs/comportamento/` (linhas marcadas com `**estranho:**`).

## Decisões do usuário (04/12/2026)

- **A3:** mantém.
- **A4:** mantém e ganha o teste de `outsourcing.write.unit`.
- **A5:** tirar dos testes `JourneyTest#sectorAndSuspension()` e `JourneyTest#scopedRoles()` as chamadas à rota de suspensão. O resto desses testes fica, porque eles provam outras linhas do mapa.
- **A1, A2 e A6 (e C12 e C13):** decididos abaixo.
- **B:** aprovados todos, exceto B3 (pediu explicação) e B12 (quer debater soluções, porque o painel pode ficar aberto em várias telas).
- **C1:** remover a tela e a rota de concessões operacionais.
- **C2:** `orders.report` sai do catálogo.
- **C3:** "ver pessoas" (`*.data.people`) sai do catálogo de Compras, Planejamento e Terceiros.
- **C4:** bloquear o envio de peça sem material correspondente. Além disso, só é possível enviar a terceiros itens cadastrados.
- **C5:** a taxa R$/hora é configuração da gestão (`costs.write`). Simular nunca grava, e quem não tem permissão de gravar simula sem alterar nada.
- **C6 e C7:** criar o botão de corrigir a estimativa de custo da OS e o de corrigir o inventário inicial de kits, ambos para o administrador.
- **C8:** não existe venda fora dos canais cadastrados, então `channelId` passa a ser obrigatório.
- **C9:** criar e publicar os fatos de preço base e de taxa por hora.
- **C10:** fato próprio para a correção do inventário de kits, com o valor antes e depois.
- **C11:** o rascunho aparece na tela depois de recarregar, e pode ser excluído.
- **A1 e C13:** remover `admin.teams`, `admin.grants` e `admin.delegate` do catálogo.
- **A2:** a rota do saldo do material passa a usar a anotação, como a rota vizinha. O código fica uniforme.
- **A6 e C12:** a revisão dos `DELETE` (pessoa, equipe e perfil) vai na URL (`?revision=`), não no corpo.
- **B3:** criar a ação `orders.correct.unit`, calculada com a mesma régua do servidor, e a tela só mostra a correção a quem a tiver.
- **B12:** a tela que passar do limite não para: atualiza a cada 30 s e mostra o aviso discreto "atualizando a cada 30 s". O limite por pessoa sobe de 3 para 10, e o da fábrica continua 200.

## Achados da Fase 0

Comportamentos estranhos achados na caracterização das lacunas (Tarefa 0.6). Ficam como estão, presos pelo teste citado, até a decisão do usuário. Os marcados **corrigido** já respondem como se esperaria: o teste citado foi invertido e prende o comportamento novo.

| Item | Rota | O que acontece | O que se esperaria | Teste |
|---|---|---|---|---|
| F0-B1 (**corrigido** em "Compras: quantidade negativa recebe a mensagem certa") | `PUT /api/units/{plant}/purchases/{id}` (o mesmo `materialQuantity` lê a quantidade de `PUT …/stock/materials/{materialId}/opening/{requestId}` e `…/receipts/{requestId}`) | Quantidade negativa (`"-1"`) responde 400 "Informe uma quantidade com até seis casas decimais": o `DecimalText` não aceita sinal, e a mensagem de formato vem antes da de quantidade positiva. Zero responde "Informe uma quantidade positiva". | Negativo responder "Informe uma quantidade positiva", como o zero. | `ProductionOrderTest#purchaseQuantityIsAPositiveDecimalWithUpToSixPlaces()` |
| FA1 | `GET /api/units/{plant}/dashboard` | Em "Movimentos do período", o grupo "Kits vendidos" soma o pedido inteiro na data da venda, mesmo depois de cancelado: a visão `sales_shift_event` não olha `cancelled_on`, e o cancelamento não gera movimento. | **Corrigido (05/12/2026):** a venda cancelada sai da soma (`V5__sales_shift_event_without_cancelled_sales.sql`); só se cancela a venda sem expedição, então ela nunca saiu. | `ProductionOrderTest#shiftDashboardLeavesACancelledSaleOutOfTheSoldKits()` |
| FC1 (**corrigido** em "Planejamento: o motivo da movimentação passa pela validação de motivo") | `PUT /api/units/{plant}/planning/movements/{key}` | O motivo do movimento de peças só passa por `trim` em `PlanningController.move`, não por `Reason.of`: um motivo feito só de caracteres invisíveis (por exemplo `U+200B`) é gravado e aparece vazio no histórico. É o defeito do B6, que escapou porque esta rota não usa `Reason`. | Recusar com 400 "Informe um motivo de até 500 caracteres", como as outras rotas com motivo. | `ProductionOrderTest#pieceMoveRefusesAReasonMadeOnlyOfInvisibleCharacters()` (era `pieceMoveAcceptsAReasonMadeOnlyOfInvisibleCharacters`) |
| FC2 (**corrigido** em "Custos: canal sem mudança não grava, não audita nem publica") | `PATCH /api/units/{plant}/costs/channels/{channelId}` | O PATCH que repete os valores gravados grava de novo, audita `costs.channel.change` e publica `ChannelChanged`, acordando o Painel sem mudança. O preço base e a condição do produto já comparam com o gravado e não fazem nada na repetição. | Sem mudança, devolver o canal sem gravar, auditar nem publicar (ADR 0010). | `SalesChannelSettingsTest#storesDefaultsAndPartialRatesInThePlantAndListingValuesPerProduct()` |
| Harness (**corrigido** em "Harness: @TestConfiguration não conta como teste sem tag") | — (regra `BoundariesTest#springFreeTestsAreTagged`) | A regra procurava o texto `@Test`, que também começa `@TestConfiguration`: uma configuração de teste do Spring sem teste reprovava como teste sem tag, e o `PortraitClock` escrevia a anotação com o pacote para escapar. | Casar a anotação inteira (`@Test\b`). | `HarnessSelfTest#springFreeTestsAreTaggedIgnoresATestConfiguration()` (era `springFreeTestsAreTaggedTakesATestConfigurationForATest`); `HarnessSelfTest#springFreeTestsAreTagged()` |
| Harness (**corrigido** em "Teste determinístico: histórico de administração não depende da janela de um minuto") | `GET /api/units/{plant}/user-administration/history` | O teste negava o líder depois de gravar as linhas de auditoria. A negativa grava em transação própria (`DenialAudit`) e `JdbcAccess.denied` só soma à linha igual do último minuto; sem uma negativa igual recente (banco novo, teste isolado ou máquina lenta), abria linha nova, com id maior, e ela ficava no topo do histórico no lugar de `login-…`. A regra de produção fica como está. | A negativa vir antes das linhas do teste: somada ou nova, fica abaixo delas. | `UserAdministrationTest#historyShowsOnlyThisPlantAndTheGroupNewestFirstInPages()` |
