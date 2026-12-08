# Fase 0: levantamento no banco do cliente

**Fonte:** cópia do banco de produção de 04/12/2026, a do corte das migrações, restaurada na réplica local.
**Consulta:** [`levantamento.sql`](levantamento.sql), numa transação `READ ONLY`. Este arquivo traz só as contagens.
**Ressalva:** cadastros e OS criados depois de 04/12 não entram. Para atualizar, rode o mesmo `levantamento.sql` no banco de produção.

| # | O que foi contado | Resultado | O que muda no plano |
|---|---|---|---|
| 0.1a | Produtos com ficha publicada | 1, ativo | A conversão assistida (4.7) tem um produto para converter |
| 0.1b | Linhas de material no nível do produto (última versão) | 4, todas de matéria-prima, nenhuma de subproduto | Vão para "Distribuir nas peças ou manter como item direto" |
| 0.1c | Peças nas fichas | 12, nenhuma em mais de um produto | Não há roteiros diferentes da mesma peça para comparar lado a lado |
| 0.1d | Produtos produtores (`output`) | 0 | Nenhuma OS de subproduto no formato antigo |
| 0.1e | OS abertas | 2 liberadas, 0 em rascunho | Seguem pelo corpo antigo congelado (4.6); nada é reescrito |
| 0.1f | Matérias-primas ativas por origem do preço | 24: 0 com compra, 0 só com custo do inventário inicial, 24 sem preço (4 delas na ficha publicada) | No primeiro dia o custo calculado aparece "sem preço" até os preços serem digitados, no cadastro ou em Compras |
| 0.1g | Subprodutos ativos | 1, marcado e sem produtor | Precisa de ficha do subproduto (Fase 2) para ter custo |
| 0.1h | Etapas das fichas sem R$/hora | 0 de 6 | A mão de obra já tem valor |

## Conclusão

A conversão é pequena: um produto e 12 peças, sem conflito de roteiro. O ponto de atenção é o preço. Nenhuma matéria-prima tem preço, então o cliente precisa digitar os preços das 4 em uso para ver o custo do kit.
