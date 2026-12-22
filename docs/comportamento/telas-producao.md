# Telas em produção (04/12/2026)

Levantamento feito com o perfil administrador, só lendo a tela e sem gravar nada. Registra a estrutura: seções, botões, campos e colunas. Nomes de pessoas, produtos e materiais do cliente ficam de fora. Cada linha é conferida contra o mapa de comportamento do contexto correspondente.

A navegação fica na URL (`?page=<página>`, `?page=order&orderId=<id>`). O menu é igual ao `frontend/packages/app/src/menu.ts`.

| Página | Seções | Ações (botões) | Campos e filtros | Colunas |
|---|---|---|---|---|
| Equipe (inicial) | Equipe; uma "Equipe de <setor>" por setor (6 setores) | — | Setor (Todos + 6) | — |
| Permissões | Pessoas e acessos; Pessoas; Equipes; Acesso efetivo | Histórico de acessos; Gerenciar perfis; Gerenciar equipes; Cadastrar usuário; selecionar pessoa; Editar usuário; Ver Kanban como <pessoa>; Excluir usuário | — | — |
| Painel do turno | Tendência e sugestão da quinzena; Matéria-prima; Subproduto; Peça; Produto; Kit; Situação atual; Produção por etapa; Capacidade de montagem; Componentes limitantes; Serviços de terceiros; Movimentos do período; Gestão; Valor das vendas expedidas; Valor liberado a terceiros | Atualizar painel; uma etapa por botão (Corte Laser, Limpeza, Emb. Parcial, Checklist, Embalagem Final, Etiquetagem, Concluídas); abrir produto | Início do período; Fim do período | Etapa, Cartões, Peças; Terceiro e lotes, Lotes abertos, A entregar |
| Custos e preços | Custo por unidade; uma seção por etapa; Preço de venda base | Configurar canais; Custo do produto; Preços por canal; Calcular custo; Salvar preço base | Produto e versão; Custo dos materiais (Média ponderada / Última compra); R$/hora por etapa (6); Serviço externo por unidade (R$); Preço base por unidade (R$) | — |
| Planejamento | Tendência e sugestão da quinzena; Matéria-prima; Subproduto; Peça; Produto; Kit; Por que …; Reposição de matéria-prima | Atualizar análise; nome do item (abre a explicação); Abrir o extrato de {material}; Simular reposição | Ficha publicada; De; Até; Material; Saldo de referência (Disponível / Físico); Limite na unidade do material | Material/Subproduto/Peça/Produto/Kit, Usado ou Vendido em 15 dias, Tendência, Pedido pelas fichas, Livre, Em produção, Para kits, Sugestão |
| Terceiros | Serviços de terceiros; Detalhe do lote; Entregas recebidas; Registrar retorno ou perda | abrir lote; Registrar retorno ou perda | Pesquisar OS, peça ou terceiro; Data do retorno; Devolvidas; Perda confirmada; Observação | — |
| Compras | Registrar compra; Histórico de compras | Registrar compra | Matéria-prima (com unidade); Fornecedor; Data da compra; Quantidade comprada; Valor total (R$); Pesquisar fornecedor; Data inicial; Data final; Material do resumo | — |
| Vendas | Registrar venda; Histórico de vendas | Registrar venda | Produto; Data; Canal (Shopee, Mercado Livre, TikTok Shop, Site próprio); Quantidade; Preço unitário (R$); Filtrar por produto, canal ou data | Produto, Inicial, Produzido líquido, Expedido, Devolvido aproveitável, Físico, Reservado à venda, Disponível |
| Engenharia | Ficha do produto e roteiro; versão escolhida | Novo; Consultar V<n>; Editar composição | Produto pai | — |
| Estoque | abas Matéria-prima / Subprodutos / Produtos; material escolhido; Utilizada nos subprodutos; Inventário inicial | Cadastrar material; Registrar inventário | Material; Quantidade inicial | — |
| Kanban | Kanban de produção; uma coluna por etapa (6 + Concluído) | Atualizar quadro | Filtrar por OS; Filtrar por etapa | — |
| Ordens de produção | lista de OS; ao abrir: situação, Materiais da ordem, Conferência de produtos acabados, Peças e roteiro | Nova OS; ‹ Ordens de produção; Imprimir OS; Acompanhar etapas; Conferir produtos | — | — |

## Ainda não percorrido em produção

- Os diálogos abertos por botões de cadastro e edição (Cadastrar usuário, Gerenciar perfis, Nova OS, Editar composição, Configurar canais e outros). Abri-los não grava nada, mas em produção só faço isso com a sua autorização.
- Outros perfis (operador, líder, regional): exigem login com essas contas. Os mesmos perfis existem na demonstração local, e o retrato das telas (Tarefa 0.4) cobre todos eles.

## Mudanças depois do levantamento

Ainda não conferidas em produção; o mapa de cada contexto as descreve com a prova.

- Engenharia, ao editar a composição: o roteiro de cada peça vira cartões, um por etapa, com "Setor", parâmetros (Tempo, Material, Informativo) e "Excluir etapa"; abaixo das peças, a seção "Roteiro do produto" com o mesmo editor ([engenharia](engenharia.md)).
- Kanban: depois das colunas das peças, uma coluna por etapa do roteiro do produto, "{nome} (produto)"; o cartão de apontamento mostra os parâmetros da etapa ([produção](producao.md)).
- Kanban, no cartão de apontamento (Economia): "Consumo real de material" com um campo "Consumo real de {material}" por material previsto na etapa e "Previsto {quantidade}" ao lado, "Incluir material da OS" para quem vê a OS inteira; em "Apontamentos da etapa", "Estornar" e a janela "Estornar apontamento?" ("Estornar apontamento" / "Manter apontamento"), e o estornado marcado "Estornado"; o "Histórico de apontamentos" ganha a coluna "Situação" ([produção](producao.md)).
- Ordens de produção, na OS liberada ou encerrada: no topo, "Economia", "Excesso" e "Economia líquida" (ou "Excesso líquido") em R$; as abas "Ordem" e "Consumo", com a tabela "Consumo da ordem" (Material, Previsto, Real, Diferença, R$); "Encerrar OS" abre a "Conferência dos materiais" (Material, Previsto, Já baixado, Sobra, Perda) antes do motivo ([produção](producao.md)).
- Painel do turno: o bloco "Estoque negativo" (Material, OS da última baixa, Falta), só quando algum material tem o livre negativo ([painel](painel.md)).
- Estoque, no material escolhido: "Estoque negativo" ao lado do nome quando o disponível é negativo, e a linha "Devolução de apontamento" no extrato, sem "Estornar" ([estoque](estoque.md)).
- Kanban (estoque de peças, 2b): o cartão mostra o excedente além do lote ("100 + 5 excedente disponíveis") e as peças recebidas do estoque ("5 do estoque"); no apontamento, "Excedente nesta etapa" e, quando as peças passam do lote fora da última etapa, a pergunta "O excedente de N peças segue para a próxima etapa ou vai para o estoque?" com "Segue para {etapa}" e "Vai para o estoque"; na primeira etapa, as peças além do saldo pedem confirmação antes de gravar ("Você informou 40 peças: 20 do lote e 20 de excedente para o estoque. Confirma?", **Confirmar apontamento**, terceiro dia, T2-06); em "Apontamentos da etapa", "100 peças + 5 excedente · estoque" (ou "· segue"); o estorno do apontamento cujo excedente já foi reservado mostra "Estorno recusado. O excedente deste apontamento já saiu do estoque", e o que desfaria unidades terminadas por outro apontamento, "Estorne antes o apontamento mais recente que terminou unidades" ([produção](producao.md)).
- Ordens de produção, aba Consumo: "Peças do estoque: N" (e o R$ delas para quem vê custos) ([produção](producao.md)).
- Estoque, aba Peças: a coluna "Custo médio" (quem vê custos) e uma sub-linha "Peça · Etapa" por etapa em que a peça parou; no "Ver", os totais por etapa e o histórico com "Excedente da OS", "Reserva automática para OS", "Devolução da OS" e "Sobra da OS" (sem "Estornar"); "Lançar movimento" ganha "Etapa" e, no inventário inicial para quem vê custos, "Custo unitário (R$)"; lança quem tem `stock.write` ou é administrador ([estoque](estoque.md)).
- Kanban, início e fim da tarefa (ADR 0026): na etapa, "Iniciar etapa" e, com o início aberto, "Em andamento" com o tempo correndo, logo abaixo "Almoço e fora do horário da equipe não contam no tempo medido." e "Cancelar início", também na etapa que já não tem peças; o cartão diz "Em andamento desde 08:12", e fica na etapa sem peças enquanto houver início aberto nela; o apontamento de quem não iniciou pede "Quanto tempo levou"; o histórico da etapa diz o "Tempo medido" ou o "Tempo informado"; no "Histórico de apontamentos", a coluna "Tempo" e o botão "Corrigir tempo" ([produção](producao.md)).
- Permissões, "Editar equipe": o "Início do intervalo" ao lado de "Intervalo (min)" no horário ([acesso](acesso.md)).
- Produtividade, por funcionário: as colunas "Tempo medido" e "Eficiência" e, na lista da pessoa, "Início" e "Tempo medido" ([produtividade](produtividade.md)).
