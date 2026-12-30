# 0007: piso de 90% de mutação no domínio

Data: 02/12/2026. Situação: aceita.

## Contexto

A cobertura de linhas diz que um teste passou pelo código, não que ele perceberia uma mudança nas regras. O teste de mutação altera o código do domínio (troca `<` por `<=`, nega uma condição, devolve nulo) e conta quantas alterações a suíte unitária mata. Os primeiros números eram 68% no backend (Pitest) e 72,3% no front (Stryker), com piso de 60% no CI.

## Decisão

- O workflow `mutation.yml` roda toda noite e falha abaixo de **90%** no backend (`./gradlew pitest -PmutationThreshold=90`) e no front (`npm run mutation`, com `thresholds.break` 90 em `frontend/stryker.config.json`; o Stryker não aceita o piso pela linha de comando).
- Só os testes sem Spring entram na conta: no backend, os marcados com `@Tag("unit")` (o `BoundariesTest` exige a marca); no front, o Vitest de `frontend/tests`.
- Alvo: `erp.*.domain` e `erp.shared.kernel` no backend; `packages/*/src/domain` no front e, desde 30/12/2026, o dinheiro e a quantidade de `packages/shared/src/format` (`money.ts` e `quantity.ts`), que leem o que a pessoa digita. A lista é o `mutate` do `stryker.config.json`.
- Desde o [ADR 0012](0012-modulos-por-contexto.md), cada módulo do Gradle roda o próprio Pitest, só com os testes unitários dele, e cada um precisa passar do piso sozinho; o `npm run mutation` (`frontend/mutation.mjs`) roda o Stryker pacote a pacote, com o mesmo piso.
- Exclusão no Pitest: só o mutante "removed call to `Intrinsics.checkNotNullExpressionValue`", descartado pelo `PlatformNullCheckFilter` (`tools/mutation-filter`, ligado ao Pitest pela configuração `pitest` do Gradle, no plugin `erp.kotlin`). É a checagem que o compilador Kotlin insere quando um valor vindo de código Java entra num tipo não nulo; removê-la não muda o resultado de nenhuma regra, então o mutante é equivalente. Eram 72 de 1.456 na medição sem filtro.
- A primeira versão usava `avoidCallsTo("kotlin.jvm.internal")`. Ela vale por linha: escondia todo mutante de qualquer linha que tivesse uma dessas chamadas, 247 ao todo, inclusive limites e condições de regra. O `!!` (`Intrinsics.checkNotNull`) continua na conta, porque ali a checagem é uma decisão de quem escreveu.
- Os modelos de leitura do domínio são cobertos pelo `DomainJsonContractTest`: ele monta cada classe de dados com valores de exemplo e compara o JSON com `erp/app/src/test/resources/contract/domain-json.txt`. Renomear, remover ou recalcular uma propriedade muda o retrato, e a mudança precisa ser aceita de propósito (apagar o arquivo e rodar o teste de novo).

## Números em 02/12/2026

- Backend: 1.355 de 1.395 (**97,1%**, contando 45 por tempo esgotado); força dos testes 98%, cobertura de linhas 99%. Dos 40 não mortos, 39 são os equivalentes abaixo; o 40º era real (observação de 1 caractere no `Supplement`, `ExternalLot.kt:32`) e ganhou teste depois da medição.
- Front: 1.477 de 1.488 (**99,3%**, contando 2 por tempo esgotado). O front não mudou desde essa medição.
- Medições anteriores do backend: 95,3% (1.335 de 1.401), antes dos testes desta rodada; 94,1% (1.114 de 1.184), com o `avoidCallsTo`, que escondia 247 mutantes e não é comparável.
- As duas medições rodam sozinhas na máquina. Outra suíte em paralelo transforma lentidão em mutante morto por tempo esgotado (46 numa rodada feita junto com o Vitest).

## Sobreviventes conhecidos

Backend: cada sobrevivente foi localizado na linha de origem, inclusive o código que o Kotlin copia de funções `inline` (o
Pitest numera essa cópia depois do fim do arquivo; o mapa fica no atributo `SourceDebugExtension` da classe, que o
`javap -v` mostra). Todos são equivalentes:

- **`this is Collection` de `any`, `all` e `none` (11).** A biblioteca começa com `if (this is Collection && isEmpty())`;
  negar o `is Collection` numa lista só pula um atalho, e o laço chega à mesma resposta. Em `Permissions.kt:171` e `:214`,
  `Simulation.kt:100`, `Routing.kt:100`, `Sheet.kt:35`, `:47` e `:53`, `Parts.kt:86` e `:91`, `Ledger.kt:78` e
  `SalesChannel.kt:89`. A outra metade da condição (`isEmpty()`) é morta pelos testes; foi assim que apareceram os dois
  estornos duplos sem teste que esta rodada cobriu.
- **`throwIndexOverflow` (8).** Proteção de `forEachIndexed` e `mapIndexed` contra mais de 2³¹ itens: `Simulation.kt:87` e
  `:91`, `Routing.kt:35`, `:47` e `:53`, `Sheet.kt:68` e `:73`, `Publication.kt:36`.
- **`checkNotNull` do compilador (8).** Valores que vêm do Java (`BigDecimal.add`, `multiply`, `Map.values`) e entram num tipo
  não nulo; nenhum desses arquivos tem `!!`. `InternalCost.kt:83`, `:96`, `:107` (duas) e `:109`, `Simulation.kt:101` e
  `:105`, `ExternalLot.kt:173`.
- **Limites que não mudam o resultado (4).** `<` virando `<=` dentro de `minOf` (`Parts.kt:121`) e de `maxOfOrNull`
  (`ExternalLot.kt:144`): o empate escolhe um valor igual. `Allocation.kt:14` e `:15`: com variação zero, os dois lados
  devolvem zero (a conferência nunca ocupa mais do que a própria quantidade) e o laço para antes de alterar uma separação.
- **Cópia original de função `inline` (3).** `ensure`, `ensureNotNull` e `ensureNoConflict` (`DomainError.kt`) rodam
  copiados em quem chama; cada cópia tem os próprios mutantes, mortos pelos testes de cada regra. Tirar o `inline` faria
  perder essa verificação por regra.
- **Getters de `value class` (3).** `PlantId.value`, `GroupId.value` e `Reason.text`: o Kotlin lê o valor desembrulhado e
  nunca chama o getter.
- **Liberação de recurso (2).** `reader.dispose()` e o fechamento do fluxo em `PhotoContent.kt`; a falta deles não muda a
  foto aceita nem a mensagem.

Esta rodada também tirou mutantes equivalentes de propósito, em vez de listá-los: retornos antecipados de `emptyList()` em
`Permissions.kt` (o mutante trocava lista vazia por lista vazia), o `Long` devolvido e nunca usado pelo `add` de
`ExternalLot.covers`, o getter de um `companion` privado em `Ledger.kt`, a quantidade positiva já recusada pelo
`Sheet.validate()` em `Publication.kt` e a checagem `module.id == "costs"` redundante em `Permissions.kt`.

Front (10), todos equivalentes:
- `pricing.ts:50` e `:52`: `amount < 0n` virando `<= 0n` só muda com zero, e `-0n` é igual a `0n`.
- `pricing.ts:106` e `:107`: `price !== null` virando `true` é redundante, porque com preço nulo as taxas e o líquido já saem nulos.
- `administration.ts:129`: o texto vazio em `setAllowed` pode virar qualquer outro que não seja `allow` ou `deny`, e a regra é removida do mesmo jeito.
- `dashboard/domain/access.ts:17` e `:28`: só mudariam com uma ação chamada "Stryker was here", que não existe.
- `indicators.ts:40`: `/[^\p{L}\p{N}]+/u` contra `/[^\p{L}\p{N}]/u` só difere em textos vazios, que não têm cor.
- `decimal.ts:13`: `text !== null` virando `true` cai em `/[1-9]/.test("null")`, falso, e o resultado continua nulo.
- `materialFile.ts:83`: o padrão `?? []` nunca é usado, porque todo código já está em `occurrences` antes de `classify`.

`money.ts` e `quantity.ts` (30/12/2026), todos equivalentes:
- `< 0n` virando `<= 0n` só muda com zero, e `-0n` é igual a `0n`.
- `/^-/` virando `/-/`: o decimal só tem o sinal na frente.
- o padrão `""` da parte inteira nunca é usado, porque `split` devolve ao menos um item.
- `displayQuantity`: o laço que corta zeros para sozinho no começo do texto, onde não há dígito.
- `displayInteger`: o formatador escreve o inteiro em texto como o `BigInt` dele.
- `entryCovering`: o livre `""` vale zero, como o `"0"`.

## Consequências

- Uma regra nova sem teste unitário que a quebre derruba o placar e o workflow noturno.
- O piso fica abaixo do número atual para absorver mutantes equivalentes de código novo; subir o número não exige mudar o piso.
- Mudanças nos modelos do domínio aparecem como diferença no retrato JSON, revisada no PR.

## Justificativa na documentação

- [Pitest: o que é teste de mutação](https://pitest.org/): a cobertura tradicional só diz qual código foi executado, não se o teste percebe um erro nele; a qualidade é medida pela porcentagem de mutantes mortos, que é o piso desta decisão.
- [Pitest: uso avançado](https://pitest.org/quickstart/advanced/): o filtro de mutantes recebe a lista de cada classe e pode retirar itens por um critério próprio. É o ponto de extensão do `PlatformNullCheckFilter`.
- [Stryker: configuração](https://stryker-mutator.io/docs/stryker-js/configuration/): com a nota abaixo de `thresholds.break`, o Stryker termina com código 1 e o build falha.
