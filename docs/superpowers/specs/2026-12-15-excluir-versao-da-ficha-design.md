# Excluir versão da ficha na Engenharia

Data: 15/12/2026. Pedido 2 de 3 na ordem de entrega. Um PR próprio, com ADR novo que revisa a 0004.

## Por quê

Na Engenharia os cadastros só crescem: cada correção publica uma versão e nenhuma sai. As versões erradas continuam em Engenharia, Nova OS, Custos e Planejamento, e alguém pode abrir OS com a errada. "Excluir cadastro" existe, mas recusa qualquer produto publicado, porque a própria ficha dele o cita.

## Objetivos

- Excluir uma versão de produto, subproduto ou peça e ela sumir de todas as listas.
- Excluir por inteiro um cadastro publicado que nunca foi usado.
- As OS já criadas com a versão continuam abrindo, apontando, encerrando e mostrando custo.

## Fora do escopo

- Restaurar versão excluída, excluir várias de uma vez, limpeza automática por idade.
- Excluir rascunho aberto.
- Excluir cadastro usado em OS, estoque, compra ou venda: continua sendo "desativar".

## Anti-objetivos (falha mesmo que funcione)

- Uma OS antiga parar de abrir, perder custo ou mudar de conteúdo.
- O número de uma versão excluída voltar com outro conteúdo.
- O banco aceitar alterar ou apagar uma publicação por outro caminho.

## O que prende uma versão (conferido no código)

- Só `production_order` guarda `(product_id, version)`, com chave estrangeira. Planejamento, Custos, Compras e Vendas não gravam versão.
- A versão do produto guarda dentro dela a ficha de cada peça (`partSheets`), então excluir uma versão da peça não altera produto nenhum.
- O rascunho que originou a versão só deixa de ser "em edição" porque existe a publicação (`SheetTables.OPEN_DRAFT`): apagar só a publicação faria o rascunho reabrir.

## Abordagens consideradas

- **A. Um botão só; some sempre, e apaga de verdade quando nenhuma OS usa (escolhida).** O usuário não precisa saber se há OS. Custo: dois caminhos no servidor.
- **B. Só esconder.** Mais simples, mas o produto publicado por engano nunca poderia ser excluído, que é parte do pedido.
- **C. Só apagar, recusando a versão com OS.** Mantém na lista justamente as versões mais antigas e usadas, e a lista continuaria crescendo.

O cliente viu a proposta A em 15/12 e não fez ressalva.

## Desenho

### Tela (prévia aprovada em 15/12)

- Com uma versão aberta em consulta, botão "Excluir V2" ao lado de "Editar composição", nas fichas de produto, subproduto e peça. Só o administrador vê, com a mesma permissão de "Excluir cadastro", conferida também no servidor (`engineering.edit` e `admin.open`, no grupo inteiro).
- Confirmação pela janela que já existe (`ConfirmDialog`): "Excluir a V2 de Vila Natalina?". Um texto só, com ou sem OS: ela sai da Engenharia, da Nova OS e de Custos, não volta, e as OS já criadas com ela continuam. Na ficha da peça, diz também que os produtos já publicados não mudam. Botões "Excluir versão" e "Manter versão".
- Depois, a tela mostra a versão atual (a maior que ficou) ou, sem nenhuma, o estado de cadastro sem ficha publicada.

### Regras

- A versão excluída sai de: botões de consulta, Nova OS, simulação de Custos, Planejamento e toda leitura da "última versão" (peças usadas em produtos, produtos a republicar, custo calculado de subproduto, uso de material).
- **Exceção no Planejamento**: enquanto houver OS aberta com a versão excluída, ela continua na lista, marcada "V2 (excluída)", porque é ali que as peças dessa OS são separadas e devolvidas. Encerrada a última, some.
- Excluir a mais nova torna atual a anterior. Custo calculado e avisos de republicação passam a seguir essa.
- O produto que congelou a versão excluída de uma peça passa a aparecer entre os que precisam ser republicados: a regra deixa de ser "congelou versão menor que a atual" e passa a ser "congelou versão diferente da atual" (`Republication.outdated`).
- **A única versão de uma peça ou subproduto citado em ficha de outro cadastro não pode ser excluída**: sem ela, o custo do subproduto sumiria das OS e o produto não poderia ser publicado. Recusa: "Esta é a única versão da ficha de SUB-10, usada em outras fichas ou em versões guardadas para as OS. Publique outra antes de excluir esta."
- **A ficha de subproduto que voltaria a valer com uma matéria-prima que virou subproduto também segura a exclusão** (revisão de 15/12): não há subproduto de subproduto. Recusa: "Sem a V2 volta a valer a V1, que usa PC-1 como matéria-prima, e PC-1 agora é um subproduto. Publique outra versão antes de excluir a V2." A ficha de produto que produz material de estoque passa pela mesma conferência de ciclo de quando é publicada.
- Consultar na Engenharia uma versão excluída guardada para OS recebe a mesma recusa da OS nova.
- Nos outros casos, sem nenhuma versão, o cadastro fica como um que nunca foi publicado: não abre OS e pode receber ficha nova.
- O número não é reaproveitado: excluída a V3, a próxima publicação é a V4.
- OS criada com a versão segue a vida inteira normalmente, inclusive a que ainda não foi liberada. OS nova com versão excluída é recusada: "A V2 desta ficha foi excluída. Escolha outra versão."
- Um rascunho em edição não muda quando uma versão é excluída.
- Excluir a mesma versão de novo responde como a primeira vez.

### Excluir cadastro

"Excluir cadastro" deixa de ser barrado pela própria ficha: conta só a citação em ficha de **outro** cadastro. Se nenhuma OS usou versão alguma dele, saem juntos as versões, os rascunhos e o cadastro. As outras recusas (estoque, compra, venda, OS) ficam como estão.

### Dados

- Tabela nova `removed_publication` (produto, versão, quem, quando), só de inclusão, na próxima migração de `db/erp`.
- Versão usada por OS: grava a linha e mais nada; o corpo fica para a OS.
- Versão sem OS: grava a linha, apaga a publicação e o rascunho dela.
- O gatilho `immutable_publication_delete` passa a aceitar a exclusão só quando a versão está em `removed_publication`. O de alteração não muda: publicação continua imutável.
- Próximo número = maior entre publicações e excluídas, mais um.
- As leituras de lista e de "última versão" usam uma visão única sem as excluídas, para a condição existir num lugar só. As leituras de uma versão pelo número (`CompositionCatalog.kit`, `ProductionCatalog.sheet`) continuam na tabela inteira, porque as OS dependem delas; Custos e Planejamento usam as mesmas, mas só chegam a uma versão pela lista. Quem recusa versão excluída é a criação da OS.
- Ao excluir o cadastro inteiro, as linhas dele em `removed_publication` saem junto, com registro na auditoria.

### Concorrência

A exclusão usa a trava do catálogo do grupo, a mesma da publicação e de "Excluir cadastro", e depois trava a linha da publicação. "Excluir cadastro" passa a travar as publicações **antes** do cadastro, na mesma ordem em que a criação da OS toca as duas; na ordem de hoje as duas ações poderiam travar uma à outra. A criação da OS lê a versão com trava compartilhada na mesma linha, dentro da transação dela. Assim, de uma exclusão e uma OS simultâneas, ou a OS entra primeiro e a versão fica guardada para ela, ou a OS é recusada.

### Auditoria

Operação nova na trilha: quem excluiu, código, nome e versão, e se foi apagada ou só retirada.

## Provas

- Domínio: número não reaproveitado; versão atual depois da exclusão; recusa da OS nova; única versão citada; produto a republicar.
- Aceite: versão com OS (some de Engenharia, Nova OS e Custos; a OS abre, libera, separa peças no Planejamento, aponta, encerra e mostra custo; encerrada, a versão some do Planejamento); versão sem OS (linha e rascunho apagados, nada "em edição"); as três espécies de ficha; cadastro publicado sem uso excluído inteiro; usuário sem administração recusado.
- Corrida (`@Races`): exclusão × criação de OS; excluir cadastro × criação de OS; exclusão × publicação; duas exclusões.
- Banco: apagar publicação fora de `removed_publication` continua barrado.

## Com quem constrói

Nome da rota, nome da visão, formato da chave na auditoria.
