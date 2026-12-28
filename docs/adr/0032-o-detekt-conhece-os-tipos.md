# 0032: o detekt roda conhecendo os tipos

Data: 28/12/2026. Situação: aceita.

## Contexto

O `detekt.yml` limita a função e o construtor a 7 parâmetros, mas a regra (`LongParameterList`) só roda quando o detekt conhece os tipos do módulo. A tarefa `detekt`, a que o estágio Fast e o CI chamavam, não os conhece: a regra ficava calada, sem aviso. A primeira passada com os tipos achou 21 funções e construtores acima do limite (o maior com 16 colaboradores), quase 300 imports sem uso e 73 cópias de lista para vararg.

## Decisão

- A `detektMain`, que recebe as bibliotecas do módulo, confere o `detekt.yml`. A tarefa `detekt` continua a ser a que se chama: ela só junta as passadas (`detektMain`, `detektLayers` e o autoteste) e fica desligada, para o mesmo código não ser analisado duas vezes.
- A `detektLayers` continua sem os tipos: nenhuma das três regras do `detekt-layers.yml` os pede.
- O limite de 7 não sobe, nem há lista de exceções. O serviço que passa dele é dividido por caso de uso, ou os colaboradores que agem juntos viram um componente **com comportamento** (o andamento da OS, o consumo do apontamento, o estoque do encerramento), nunca um saco de dependências. A rota com muitos filtros recebe um objeto de consulta.
- A divisão não muda a regra: o método que abre a transação continua um só, e os componentes rodam dentro dela, na mesma ordem de travas (OS, peças, materiais) e com os mesmos fatos (ADR 0010).
- `SpreadOperator` não vale em `adapters/persistence`: o JDBC do Spring recebe os parâmetros da consulta como vararg, e copiar uma lista curta não pesa ao lado da ida ao banco. Fora dali, vale.

## Consequências

- `OrderLifecycle` deu lugar a `OrderCreation`, `OrderRelease` e `OrderClosing`; o apontamento saiu de `ExecutionService` para `StageReporting`; conferência, recontagem, preços de compra, taxas por etapa e histórico de acessos separam a leitura da escrita.
- O detekt passa a depender da compilação do módulo, e a passada demora mais na primeira vez.
- O filtro malformado num objeto de consulta responde o mesmo 400 "Dados inválidos." que o recebido um a um (`EntryIntegrityTest#malformedFiltersGetTheSameFixedMessage()`).
- O `detektLayersSelfTest` tem um caso errado para as regras com tipos: um construtor de 8 parâmetros e um import sem uso. Se o detekt perder as bibliotecas ou a regra for desligada, ele reprova.

## Justificativa na documentação

- [detekt: resolução de tipos](https://detekt.dev/docs/gettingstarted/type-resolution/): a tarefa `detekt` roda sem os tipos e a `detektMain`, com eles; sem os tipos, as regras que precisam deles não rodam.
- [detekt: regras de complexidade](https://detekt.dev/docs/rules/complexity/): `LongParameterList` está marcada como regra que exige os tipos; `CyclomaticComplexMethod` e `ComplexCondition`, as da `detektLayers`, não estão.
- [detekt: regras de desempenho](https://detekt.dev/docs/rules/performance/): `SpreadOperator` acusa a cópia inteira da lista antes da chamada, que é o custo aceito só na persistência.
- [Spring MVC: objeto de consulta](https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-methods/modelattrib-method-args.html): o parâmetro que não é um valor simples é montado pelo construtor com os parâmetros do pedido, e o erro de conversão vira `MethodArgumentNotValidException`.
