# 0055: o administrador ajusta o estoque para o que contou

Data: 30/12/2026. Situação: aceita. Completa o [0054](0054-contar-o-estoque-e-do-administrador.md) e substitui duas operações: a correção do inventário inicial de produto acabado e o ajuste para mais de peças do [0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md).

## Contexto

O inventário inicial só entra em item sem lançamento. Depois disso, cada saldo se corrigia de um jeito: o produto, mudando o próprio inventário inicial, e nunca abaixo do vendido; a peça, com um ajuste que só somava; a matéria-prima e o intermediário, com nada. O administrador que conta a prateleira precisa dizer quanto há, a qualquer momento.

## Decisão

- **Uma operação só, nos quatro saldos.** Em Estoque, nas quatro abas, "Ajuste do estoque" mostra o estoque atual (o físico) e pede para quanto ajustar, zero ou mais. Só o administrador (`admin.open`) a vê e a envia. Na peça, vale por etapa, também na que saiu do roteiro e ainda tem movimento.
- **O pedido leva os dois valores.** Com a conta travada, se o físico já não é o que a pessoa viu, a resposta é 409, e nada é gravado. Se é, grava-se a diferença. A mesma chave com os mesmos dados não grava outra vez.
- **O ajuste é um lançamento, e a história não muda.** Material: `stock_movement` do tipo `adjustment`, com sinal. Peça: `piece_movement` do tipo `adjust`, que não muda o custo médio, nem indo a zero. Produto: uma linha em `finished_adjustment`, com a soma em `finished_stock.adjusted`, que o banco mantém; o inventário inicial fica como foi lançado.
- **Pode ficar abaixo do reservado ou do vendido.** O físico contado é o que vale, e o disponível fica negativo, com o alerta que já existia. Na peça, vale também para o que as OS abertas guardam: a reserva delas não diminui, e o livre negativo é o que falta. As recusas de venda, separação e kit continuam as mesmas. O que devolve ao disponível, ou não tira dele, continua entrando.
- **Não se estorna.** Um ajuste errado se corrige com outro ajuste, que parte do físico de agora.
- **Fica nos dois registros.** `stock.adjust` entra na auditoria na mesma transação: quem, quando, o item, a etapa e de quanto para quanto. Ela aparece no Histórico de acessos e no log do servidor.
- As linhas antigas continuam legíveis. O antigo ajuste para mais (`gain`) continua estornável pelo administrador, e `stock.opening.correct` mantém o texto no Histórico.

### Alternativas recusadas

- **Mandar só a diferença.** Duas pessoas com a mesma contagem a lançariam duas vezes.
- **Mudar o inventário inicial.** Apaga o que foi lançado, e não diz quando a diferença apareceu.

## Migração e volta

A `V12` acrescenta um tipo ao `check` do razão, uma coluna com valor padrão e uma tabela. A versão anterior da API roda sobre o esquema novo enquanto não houver ajuste. Depois do primeiro, ela não reconhece o tipo `adjustment` no extrato do material nem `adjust` no da peça, e não soma `adjusted` no produto: a volta, então, pede uma correção para a frente, e não a versão antiga.

## Consequências

- Com ajuste, o físico do produto é inventário + produzidos + devolvidos − vendidos − usados em kits + ajustes.
- Em Vendas, "Ver movimento" mostra a parcela "Ajustes do estoque" quando ela existe, e a conta fecha com o físico.
- O produto acabado ajustado não recebe mais o inventário inicial, mesmo que os ajustes somem zero: ele já foi contado. Nas peças, os dois convivem, e o inventário lançado depois do ajuste soma.
- Ajustar as peças prontas não muda o que cada OS guarda.
- O custo médio que o ajuste manteve continua no lançamento seguinte sem custo, enquanto a soma dos movimentos da peça está em zero ou menos.
- Na peça com separação anterior à guarda das OS, um ajuste para mais desfeito por outro para menos deixa o livre abaixo do que era, com o alerta, até as OS deixarem de guardar as peças. A separação não muda, porque confere o livre com o que a OS guarda.
- O ajuste para menos de um produto intermediário não mexe na sobra gravada de cada entrada (`internal_receipt.remaining`), que pode passar do físico: o estorno de uma dessas entradas é recusado, e a baixa seguinte ainda leva o custo do lote dela.
- Protegem a decisão `StockAdjustmentFlowTest`, `StockAdjustmentRulesTest`, `KitSeparationFlowTest#anAdjustmentBelowWhatTheOrdersKeepLeavesTheFreePartsNegative`, `CommandRacesTest#rivalAdjustmentsOfTheSameBalanceHaveOneWinner` e `RecentUpgradeTest`; na tela, `stock-adjustment.test.tsx`.

## Justificativa na documentação

Quem ajusta, e que o disponível pode ficar negativo, é regra do cliente. A documentação sustenta o mecanismo que a cumpre.

- [MariaDB: SELECT ... FOR UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update): a linha lida fica travada até o fim da transação, e nenhuma outra a grava nem a trava nesse meio. É o que faz o segundo de dois ajustes ler o físico que o primeiro deixou, e ser recusado.
- [MariaDB: CHECK](https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint): a expressão é conferida antes de a linha ser incluída ou alterada, e a falsa recusa a linha; `alter table` tira e põe a regra pelo nome. Assim o tipo novo entra no razão sem afrouxar os outros.
- [MariaDB: CREATE TRIGGER](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger): o gatilho `after insert` roda para cada linha incluída e lê os valores dela em `new`. A soma dos ajustes do produto muda com o lançamento, seja quem for que o grave.
- [MariaDB: EXISTS](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/joins-subqueries/subqueries/subqueries-and-exists): verdadeiro quando a subconsulta traz ao menos uma linha, seja qual for o valor dela. O produto com qualquer ajuste está contado, mesmo que eles somem zero.
- [Spring: @Transactional](https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/annotations.html): a chamada que passa pelo proxy abre a transação, e a propagação padrão, `REQUIRED`, participa da que já existe. O ajuste e a auditoria dele gravam juntos ou não gravam.
