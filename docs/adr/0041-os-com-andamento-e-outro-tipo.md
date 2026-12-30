# 0041: a OS com o andamento é outro tipo

Data: 29/12/2026. Situação: aceita.

## Contexto

Quase toda conta da Produção (disponível de cada etapa, por conferir, vaga da separação, custo do encerramento) depende de quatro coisas guardadas em lugares diferentes: a linha da OS, as separações do Planejamento, as remessas de Terceiros e a perda depois do roteiro do produto. Enquanto todas são campos da `ProductionOrder`, com valor padrão vazio, a OS sem elas tem a mesma cara da OS completa, e a conta depende de cada serviço lembrar de preenchê-las.

## Decisão

- `ProductionOrder` só tem o que a linha dela guarda.
- `OrderInWork` é a OS com o andamento: `order`, `separations`, `partner` (`PartnerProgress`: etapas, kits mandados, com o terceiro e perdidos lá) e `finishedLost`. Nenhum dos quatro tem valor padrão.
- Só o `OrderProgress` a monta, com `order` (uma OS, com trava ou sem) e `orders` (várias, com uma leitura de cada coisa para todas). O próprio tipo devolve a OS alterada: `with` simula uma separação, e `receiving` soma as peças que acabam de chegar do estoque.
- A função do domínio que lê o andamento recebe `OrderInWork`; a que só lê a linha continua com `ProductionOrder`.
- Quem grava no meio de um caso de uso e precisa do estado novo o relê com `OrderProgress.refreshed`.

## Consequências

- Esquecer uma das partes deixa de ser possível: o código que passa a OS sozinha para uma conta do andamento não compila.
- Quem só precisa de uma das partes lê as quatro. São leituras por chave, uma de cada para todas as OS da requisição, e a da perda só acontece na OS com roteiro do produto.
- Antes de qualquer trabalho na OS, o que ela precisa do estoque de peças sai só da linha (`PartNeeds.unstarted`).
- O construtor é `internal`, o que barra os outros módulos. Dentro da Produção protegem a decisão `BoundariesTest.onlyOrderProgressBuildsTheOrderInWork` (só o `OrderProgress` e o próprio tipo a constroem) e `BoundariesTest.theOrderHasOnlyWhatItsRowKeeps` (todo campo da `ProductionOrder` sai da linha que o repositório lê), com o caso errado de cada uma no `HarnessSelfTest`.

## Justificativa na documentação

- [Kotlin: modificadores de visibilidade](https://kotlinlang.org/docs/visibility-modifiers.html): `internal` vale dentro do mesmo módulo, que no Gradle é um conjunto de fontes, e o de teste enxerga o `internal` do principal. Por isso o construtor fica fechado para os outros módulos e aberto para os testes da Produção, e por isso, dentro do módulo, quem confere é uma regra do harness.
