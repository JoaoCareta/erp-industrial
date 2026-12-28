# 0031: a transação de dentro usa um pool próprio

Data: 28/12/2026. Situação: aceita.

## Contexto

Dois lugares abrem uma transação dentro de outra (`REQUIRES_NEW`): a auditoria da negativa (`DenialAudit`), que precisa ficar gravada mesmo com o comando negado desfeito, e a reserva automática de peças (`PartAutoReservation`), que roda depois do commit de quem pôs a peça no estoque, com a conexão dele ainda presa. Nos dois, a thread segura uma conexão e pede outra ao mesmo pool, que tem 10. Com o pool todo na mão de quem está de fora, ninguém recebe a segunda conexão nem devolve a primeira, e todos esperam o limite do pool (30 s).

Aumentar o pool só muda o número de pedidos que o trava. Gravar a auditoria na transação de fora a perderia no rollback.

## Decisão

- As transações de dentro saem de um segundo pool, `nested`, com 2 conexões. O `DataSource` da aplicação (`PoolByTransaction`, em `platform/persistence`, `NestedPool.kt`) roteia entre os dois. Eles nascem da mesma configuração (`spring.datasource.hikari.*`: isolamento, SQL inicial, limites) e fecham juntos; só o tamanho muda.
- Quem diz qual pool usar é o gerenciador de transação (`SuspensionMarker`): ele marca a thread quando suspende a transação de fora e tira a marca quando a retoma. Nenhum caso de uso sabe que há dois pools.
- A transação de dentro nunca abre outra. Uma terceira sairia do mesmo pool que a segunda, e a espera em círculo voltaria; por isso o gerenciador recusa na hora, com `IllegalStateException`.

## Consequências

- A API usa até 12 conexões do banco, e não 10, sem contar as da partida (migrações).
- Um `REQUIRES_NEW` novo já nasce no pool certo. Um dentro do outro falha no primeiro teste que passar por ele.
- `NestedPoolTest` prova, com o pool principal de 2: duas negativas simultâneas respondem 403 e ficam auditadas, a reserva automática anda com o pool principal todo ocupado, e a transação dentro da de dentro é recusada. `NestedPoolSettingsTest` prova a configuração igual e o fechamento dos dois.

## Justificativa na documentação

- [Spring: propagação da transação](https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/tx-propagation.html): a conexão de fora continua presa enquanto a de dentro pede a dela, o que pode esgotar o pool e travar todos. A página só aceita `REQUIRES_NEW` com um pool maior que o número de threads simultâneas. O pool separado tira a de dentro dessa disputa.
- [HikariCP: tamanho do pool](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing): para não travar, o pool precisa de `Tn × (Cm − 1) + 1` conexões, sendo `Cm` quantas cada thread segura ao mesmo tempo. A página pede para resolver na aplicação antes de aumentar o pool. Separadas, cada thread segura uma de cada pool (`Cm = 1`), e o tamanho deixa de depender do número de threads; as 2 conexões são para dar vazão.
- [Spring: AbstractRoutingDataSource](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/datasource/lookup/AbstractRoutingDataSource.html): escolhe o destino por uma chave que costuma vir do contexto da transação preso à thread, que é o uso feito aqui.
- [Spring: AbstractPlatformTransactionManager](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/transaction/support/AbstractPlatformTransactionManager.html): `doSuspend` e `doResume` são os pontos de extensão para suspender e retomar a transação corrente, e é neles que a marca entra e sai.
