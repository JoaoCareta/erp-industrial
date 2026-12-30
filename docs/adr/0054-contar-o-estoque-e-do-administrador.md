# 0054: contar o estoque é do administrador

Data: 30/12/2026. Situação: aceita. Revê, quanto ao inventário inicial e ao ajuste para mais, a linha "Quem lança" do [0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md). Completada pela [0055](0055-ajuste-do-estoque.md): o ajuste do estoque substitui o ajuste para mais e a correção do inventário de produto acabado.

## Contexto

O inventário inicial e o ajuste para mais dizem quantas unidades há, sem um fato da fábrica por trás. Quem tinha `stock.write` lançava os dois, e só a correção do inventário de produto acabado pedia administrador.

## Decisão

- Só o administrador (`admin.open`) lança e estorna o inventário inicial, nos três saldos (matéria-prima e intermediário, peças, produto acabado), e o ajuste para mais de peças. A correção do inventário de produto acabado já era só dele.
- Todo o resto continua com as permissões que tinha: entrada manual de material, compra, produção, excedente, devolução, perda, montagem, separação e os estornos deles.
- A tela não oferece essas operações a quem não é administrador. O material sem inventário inicial diz isso, e quem lança no estoque começa por uma entrada.

## Consequências

- A recusa é 403, auditada como as outras de permissão. O estorno se decide pela origem do movimento (`StockCounting`).
- Protegem a decisão `PartStockTest#onlyTheAdministratorCountsAndAdjustsParts`, `PartStockTest#onlyTheAdministratorCountsMaterials` e `PartStockTest#onlyTheAdministratorCountsFinishedProducts`; na tela, `stock.test.tsx`.

## Justificativa na documentação

Quem conta o estoque é regra do cliente. A documentação sustenta o mecanismo que a cumpre.

- [Spring MVC: interceptação](https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-servlet/handlermapping-interceptor.html): o `preHandle` roda antes do handler e, quando interrompe, o handler não é chamado. É onde `@RequiresAction` exige `admin.open` nas rotas de inventário. O estorno depende do movimento de origem, que só o caso de uso conhece, e por isso é conferido por ele, antes de lançar.
