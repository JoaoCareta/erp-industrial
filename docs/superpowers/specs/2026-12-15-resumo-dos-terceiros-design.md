# Resumo dos terceiros

Data: 15/12/2026. Pedido 1 de 3 na ordem de entrega (os outros: excluir versão na Engenharia; produtividade e manutenção). Um PR próprio.

## Por quê

O cliente precisa filtrar por terceiro ou por data para saber o que foi entregue a cada um e fazer os pagamentos. Hoje a tela Terceiros lista os lotes um a um, com busca por texto, sem período e sem total: para pagar, alguém abre lote por lote e soma à parte.

## Objetivos

- Filtrar por terceiro, por período, ou pelos dois.
- Ver quanto pagar a cada terceiro no período, com os lotes que formam o total.
- Ver também o que foi entregue a ele, inclusive o que ainda não voltou.

## Fora do escopo

- Marcar como pago, data de pagamento, comprovante. Decisão já registrada em `docs/aderencia-requisitos-industriais.md`: o pagamento fica no Financeiro, fora do ERP.
- Cadastro de terceiros (o nome continua digitado na remessa) e juntar nomes com grafias diferentes.
- Exportar ou imprimir em formato próprio.

## Anti-objetivos (falha mesmo que funcione)

- Um total que não bate com o bloco Gestão do Painel do turno no mesmo período.
- Mostrar preço a quem não tem acesso a custos e preços de terceiros.
- Somar no "a pagar" um lote ainda não liberado.

## Abordagens consideradas

- **A. Resumo dentro da tela Terceiros (escolhida).** Um bloco novo acima do detalhe do lote, lendo os lotes que já existem, sem tabela nova. Reaproveita a permissão e o detalhe do lote.
- **B. Cadastro de terceiros, com o resumo em cima dele.** Resolve grafias diferentes, mas exige cadastro, migração dos nomes antigos e mudança na remessa. O cliente pediu o resumo, não o cadastro. Fica para quando nomes repetidos atrapalharem.
- **C. Relatório no Painel do turno.** Junta com a Gestão, mas tira o resumo de perto do lote que ele explica e depende da permissão do Painel.

O cliente viu a proposta A em 15/12 e não fez ressalva.

## Desenho

### Tela (prévias em `output/previas-tres-pedidos/4-terceiros*.png`)

Bloco "Resumo por terceiro" na tela Terceiros, entre os números gerais e a lista de lotes. Aprovado pelo cliente em 15/12, com mais respiro vertical entre o título, os filtros, o nome do terceiro e a tabela, como na prévia.

- Filtros: **Terceiro** ("Todos" ou um nome já usado), **Período de** ("Liberação para pagamento" ou "Envio ao terceiro"), **De** e **Até**.
- Abre com "Todos", "Liberação para pagamento", do primeiro dia do mês até hoje. As duas datas são opcionais, como em Compras: sem elas, o filtro é só o terceiro e cobre o histórico inteiro. Data final antes da inicial é recusada.
- Com **Todos**: uma linha por terceiro com lotes no período, o grupo de colunas **Peças** (enviadas, devolvidas, perdas, em aberto hoje), o grupo **Kits** (enviados, devolvidos, perdas, em aberto hoje) e o total a pagar; no pé, o total de cada coluna. O nome abre aquele terceiro. O terceiro que só tem serviço em aberto também aparece, com zero lotes no período.
- Com **um terceiro**: uma linha por lote com lote e OS, serviço, enviado em, liberado em, os grupos **Peças** e **Kits** (enviadas, com os complementos, devolvidas e perdas), valor unitário e a pagar; no pé, o total de cada coluna. O lote abre o detalhe que já existe na tela.
- Com um terceiro, o que está em aberto vem numa frase abaixo da tabela: quantos lotes ainda não foram liberados e quantas peças ou kits faltam entregar.
- **Em aberto** não depende do período nem do tipo de data: são os lotes de hoje com pendente maior que zero (`external_lot_balance.pending`).
- **Peças e kits ficam sempre em colunas separadas** (pedido do cliente em 15/12), nunca na mesma célula nem somados juntos. O cabeçalho tem dois níveis, com "Peças" e "Kits" em cima. Sem movimento daquela unidade, a célula mostra "—". Os dois grupos aparecem sempre, mesmo sem kits, para as colunas não mudarem de lugar. Em tela estreita, a lista rotulada diz a unidade em cada rótulo ("Kits enviados").

### Regras

- **A pagar** = valor unitário × devolvidas, só do lote liberado; é a mesma conta de `outsourcing_management_posting`, e a soma por período de liberação é igual à da Gestão. O lote não liberado aparece no filtro por envio com "Ainda não liberado" no lugar do valor e fora do total.
- O lote do contrato antigo, que paga conforme devolve e nunca é "liberado", aparece só no filtro por envio, com "Serviço sobre peças devolvidas" no lugar do valor e fora do total, como já acontece na Gestão; o valor dele continua no detalhe do lote. Ele só conta em aberto enquanto tiver pendente.
- **Retorno lançado com atraso**: a liberação usa a data do retorno, não a do lançamento. Um retorno de 30/12 digitado em 03/01 entra em dezembro, e quem já pagou dezembro precisa consultar dezembro de novo. É a regra que a Gestão já segue, e o ERP não guarda o dia do lançamento nem o que foi pago. Fica como limite conhecido, dito em `docs/comportamento/terceiros.md`.
- Terceiro é o nome digitado na remessa. Nomes iguais sem contar maiúscula, acento e espaço nas pontas são o mesmo terceiro (`Text.key`), mostrado com a grafia da remessa mais recente. O bloco de terceiros do Painel continua agrupando pelo nome exato; não muda neste PR.
- Datas são dias da fábrica, como `release_date` e `shipped` já são gravados.
- Valor unitário, a pagar e totais em dinheiro só vão na resposta para quem tem `outsourcing.data.costs` e `outsourcing.data.prices`; sem eles as colunas não existem. Todo o resto pede `outsourcing.open`.

### Remessa

O campo "Terceiro" passa a sugerir os nomes já usados (`<datalist>` nativo), para reduzir grafias diferentes. Digitar um nome novo continua valendo.

### Servidor

- Uma leitura nova em `erp/outsourcing` (rota só de consulta, `@UnitRoutes`, sem comando nem tabela nova): filtros validados no domínio, SQL só em `adapters/persistence`.
- Totais calculados no servidor sobre o filtro inteiro; as linhas são paginadas como as outras listas do projeto, então o total não depende da página.
- Uma leitura dos nomes de terceiros já usados na unidade, para o filtro e para a remessa.

## Provas

- Domínio: período com as duas datas, uma ou nenhuma, e a recusa; terceiro só com serviço em aberto; agrupamento por nome; total só de liberado; peça e kit separados.
- Aceite: lote completo, encerrado com perda, com complemento e aberto; o total do período igual ao da Gestão; sem permissão de preço, nenhum valor na resposta; outra unidade não aparece.
- Front: filtros, "Todos" → um terceiro → lote, recusa de período, lista vazia ("Nenhum lote liberado no período.").

## Com quem constrói

Nomes de rota e tipos, forma da paginação, índice em `external_shipment` se o plano de execução pedir.
