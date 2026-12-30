# 0043: a edição de um cadastro manda a revisão da tela

Data: 30/12/2026. Situação: aceita. Estende aos demais cadastros o que pessoas, perfis, equipes e rascunhos de ficha já faziam.

## Contexto

Setores, itens do cadastro da Engenharia, máquinas e preventivas gravavam o formulário inteiro sem conferir se o cadastro ainda era o que a tela mostrava. A trava do [ADR 0010](0010-toda-acao-e-atomica.md) põe duas gravações em fila, mas não diz que a segunda foi preenchida sobre uma versão antiga: com duas pessoas no mesmo cadastro, a alteração de uma sumia sem aviso.

## Decisão

- `sector`, `item`, `machine` e `machine_plan` têm `revision int not null default 1`, que avança em toda gravação que muda a linha. A leitura devolve a revisão, e a edição a manda no corpo.
- O comando trava a linha, lê a revisão gravada e só então decide. Diferente da enviada, ou sem revisão no pedido, a resposta é 409 com "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual". A regra é uma função só, `requireUnchanged`, no kernel.
- A edição que não muda nada é aceita com qualquer revisão, sem gravar, avançar a revisão nem publicar: é o que faz o reenvio depois de uma queda de rede responder como o primeiro envio. No item, a foto enviada entra na comparação, já codificada de novo pelo servidor, e a marca que não veio vale a gravada. Em pessoas, perfis e equipes, que já tinham revisão, o reenvio continua recebendo o 409.
- A tela manda a revisão que mostrava quando a edição começou, mesmo que a lista tenha sido relida no meio ou que o envio tenha ficado sem resposta e seja repetido depois de recarregar a página, e mantém o que foi digitado depois da recusa. Só o formulário em que ninguém mexeu acompanha a releitura.
- A recusa relê a lista de itens e a de máquinas, sem trocar a edição aberta: abrir o cadastro de novo parte da versão atual.
- O `PUT` da máquina e da preventiva também cadastra. O cadastro novo vai sem revisão.
- A foto e a família do item vão no mesmo `PUT` e avançam a mesma revisão. O preço da matéria-prima é de Compras, por fábrica, e não a avança; o uso do setor (equipes, regras) e a manutenção registrada também não, porque não mudam o cadastro.
- O item copiado para dentro de uma ficha publicada não leva a revisão: o corpo das versões não muda.
- `scripts/inventory.py` (`editsCarryTheRevision`) reprova a rota `PUT` de edição cujo corpo não tenha `revision` no `openapi.json`. Edição é o `PUT` do caminho que também tem `DELETE`: o registro fica, e pode ser alterado e excluído. É também o `PATCH` com campo obrigatório, que manda o formulário inteiro, e o `PUT` que leva `active` no corpo, do cadastro que se desativa em vez de excluir. O caminho que termina na chave do próprio comando (`requestId`) é um lançamento, que não se edita. Não há lista de rotas dispensadas.
- Ficam fora da regra os `PUT` sem `DELETE` no mesmo caminho e sem `active`, e os `PATCH` sem campo obrigatório, como preço, taxas e canais: cada um grava um valor, e não um formulário lido antes.

## Versão anterior e volta

- As colunas têm valor padrão: a versão anterior, no ar por instantes durante a troca ou de volta depois dela, grava sem conhecê-las, e o registro novo nasce em 1. A edição feita por ela não avança a revisão, então a tela nova não a percebe enquanto as duas versões convivem.
- A tela aberta antes da troca não manda revisão. A edição dela recebe o 409; recarregar traz a tela nova. O cadastro novo de máquina e de preventiva dela continua aceito.
- A tela nova diante da versão anterior manda um campo que ela ignora.

## Consequências

- Quem perde a corrida abre de novo o cadastro e refaz a alteração sobre a versão atual; o sistema não junta as duas.
- Pessoas, perfis e equipes mantêm a frase deles ("O cadastro foi alterado. Atualize a ficha."), e os rascunhos, a deles.
- `CommandRacesTest` e `MachineMaintenanceFlowTest` correm duas edições com a mesma revisão: uma vence, a outra recebe o 409.

## Justificativa na documentação

- [MariaDB: SELECT ... FOR UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update): a linha fica travada até o fim da transação, e as outras não conseguem gravá-la. É o que garante que a revisão conferida ainda é a gravada na hora do `update`.
- [MariaDB: ADD COLUMN instantâneo no InnoDB](https://mariadb.com/docs/server/server-usage/storage-engines/innodb/innodb-online-ddl/instant-add-column-for-innodb): a coluna `NOT NULL` incluída precisa de valor padrão, que vale para cada linha que já existe. É por isso que a migração não precisa de carga e a versão anterior continua gravando.
- [Jackson: anotações](https://github.com/FasterXML/jackson-annotations/wiki/Jackson-Annotations): `@JsonInclude` escolhe quando a propriedade é escrita. Nula, a revisão não aparece no corpo gravado de uma ficha.
- [React: useState](https://react.dev/reference/react/useState): o estado guarda o valor entre as renderizações, e só o `set` o troca. É onde fica a revisão do começo da edição, que a releitura da lista não alcança.
