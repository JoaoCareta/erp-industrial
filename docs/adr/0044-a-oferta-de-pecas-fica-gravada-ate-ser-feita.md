# 0044: a oferta de peças fica gravada até ser feita

Data: 30/12/2026. Situação: aceita. Substitui o teto aceito na reserva automática do [ADR 0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md).

## Contexto

A reserva automática oferece às OS a peça que entrou no estoque, depois do commit da entrada e em transação própria. O ADR 0017 aceitou um teto: se a oferta falhasse, por uma queda ou por uma trava, a peça ficaria livre até a próxima entrada dela ou a próxima liberação, com uma OS à espera.

## Decisão

- A oferta que falta fazer é uma linha de `part_offer`: fábrica, chave, grupo, peça e etapa. Cada movimento que publica `PartMoved` grava a dele na mesma transação (`MovedParts`). A separação cancelada também devolve peças ao livre, sem movimento: ela grava uma por peça, com chave própria. O encerramento da OS, que cancela as separações em aberto dela, faz o mesmo, junto com a devolução e a sobra: um aviso só, com todas. A oferta apaga as que leu, na transação dela (`PartOfferService`). Ou a peça foi oferecida, ou a linha continua lá.
- Depois do commit, `PartAutoReservation` lê as pendentes da fábrica numa consulta só, com qualquer número de peças na entrada, e oferece cada peça·etapa uma vez. As da entrada vão primeiro (`PartsToOffer`), para não esperar pelas que falham; as que sobraram de antes saem na mesma passada, seja qual for a peça que entrou.
- Ao fim da partida, enquanto a API já pode receber pedidos, o sistema faz as de todas as fábricas (`ApplicationRunner`), uma vez. A falha vai ao log e não impede o arranque. É seguro correr junto com os pedidos: a oferta da partida toma as mesmas travas que a de uma entrada e decide pelo saldo lido depois delas, então as duas nunca reservam a mesma peça.
- Cada peça·etapa tem a própria transação. A que falha vai ao log, continua pendente e não segura as outras. Cada passada tenta cada uma uma vez: quem repete é a próxima entrada ou a próxima subida, nunca um laço.
- O que se reserva não sai da linha, e sim do saldo e da necessidade lidos depois das travas. Por isso:
  - duas ofertas da mesma peça ao mesmo tempo reservam uma vez: a segunda espera a trava e não acha o que reservar;
  - a entrada estornada antes da oferta, ou a OS que deixou de esperar, não reserva nada, e a pendência sai.
- A chave é a do movimento, ou uma própria no cancelamento e no encerramento, e não a peça·etapa. A entrada só inclui uma linha dela, sem esperar por ninguém, e a oferta apaga só as que leu: a entrada gravada no meio de uma oferta mantém a sua.
- A pendência é a última trava da oferta: OS → peças → materiais → pendência.

## Versão anterior e volta

A versão anterior, no ar durante a troca ou de volta depois dela, não conhece `part_offer`. Ela segue como antes: oferece a peça depois do commit e, se a oferta falhar, a peça fica livre até a próxima entrada dela. Nada quebra, porque a tabela é nova, nenhuma outra aponta para ela e nenhuma coluna mudou. Desde a `V10`, a chave estrangeira dela é a conta da peça, e não o movimento, porque a oferta do cancelamento não tem um; a linha da versão anterior cabe nas duas. A linha que esta versão deixou espera a volta dela. Oferecê-la mais tarde não reserva em dobro, porque a conta é feita com o saldo da hora.

## Consequências

- A OS que espera uma peça a recebe na próxima entrada de qualquer peça da fábrica, ou na próxima subida.
- Cada transação que move peças faz a mais uma gravação em lote e uma leitura; cada peça·etapa oferecida, uma exclusão. Sem lançamento de peça, nada muda.
- O custo do comando cresce com o número de peças·etapas soltas: cada uma tem a própria transação, que relê as OS liberadas e as em andamento da fábrica. Vale para o encerramento e o cancelamento da separação como para a entrada, e quem comanda espera.
- A oferta que falha sempre é tentada de novo a cada entrada da fábrica, e quem lançou espera por essa tentativa. O log diz qual peça é. Não há limite de tentativas: a tabela só guarda o que falhou.
- Testes que protegem a decisão: `PartStageStockTest` (`anOfferThatFailedIsMadeAgain`, `theStartMakesTheOfferThatFailedOnlyOnce`, `anEntryReversedBeforeItsOfferLeavesNothingPending`, `aCancelledSeparationOffersItsPartsToTheOrdersThatWait`, `aClosedOrderOffersTheSeparatedPartsToTheOrdersThatWait`, `aClosedOrderWithLeftoversAndASeparationWarnsOnce`), `CommandRacesTest` (`aCancelledSeparationAndAReleaseNeverLeaveThePartIdle`, `aClosedOrderAndAReleaseNeverLeaveThePartIdle`) e `PartAutoReservationTest` (`anOfferThatAlwaysFailsStaysAndNeverHoldsTheOthers`, `anEntryOffersItsPlantAndTheStartOffersEveryPlant`, `whatJustEnteredIsOfferedFirst`, `aQueueThatCannotBeReadNeverStopsTheStart`).

## Justificativa na documentação

- [Spring: TransactionSynchronization](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/transaction/support/TransactionSynchronization.html): depois do commit, a conexão ainda participa da transação encerrada, sem outro commit, e a página manda usar `REQUIRES_NEW` para o que grava. A exceção em `afterCompletion` vai ao log e não chega a quem chamou. Por isso a falha da oferta não aparece para ninguém, e a pendência precisa estar gravada antes.
- [Spring: propagação](https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/tx-propagation.html): em `REQUIRES_NEW`, a transação de dentro confirma ou desfaz sozinha e solta as travas ao terminar. É o que deixa uma oferta falhar sem levar as outras.
- [Spring Boot: ApplicationRunner](https://docs.spring.io/spring-boot/4.0/reference/features/spring-application.html): roda ao fim da partida, antes de a aplicação se declarar pronta para o tráfego. O servidor web já está no ar nessa hora, por isso a oferta não conta com estar sozinha.
- [MariaDB: níveis de isolamento](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/set-commands/set-transaction): em `READ COMMITTED`, cada leitura tem o próprio retrato, então a segunda oferta enxerga o que a primeira reservou; a exclusão trava só os registros que examina, sem os intervalos, e não segura a inclusão de outra pendência.
- [MariaDB: chaves estrangeiras](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/optimization-and-indexes/foreign-keys): a linha filha exige a linha-mãe, e `on delete cascade` leva a exclusão a ela. A pendência nunca existe sem a conta da peça.
