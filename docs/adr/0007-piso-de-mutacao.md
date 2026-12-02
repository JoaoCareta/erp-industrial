# 0007: piso de 90% de mutação no domínio

Data: 02/12/2026. Situação: aceita.

## Contexto

A cobertura de linhas diz que um teste passou pelo código, não que ele perceberia uma mudança nas regras. O teste de mutação altera o código do domínio (troca `<` por `<=`, nega uma condição, devolve nulo) e conta quantas alterações a suíte unitária mata. Os primeiros números eram 68% no backend (Pitest) e 72,3% no front (Stryker), com piso de 60% no CI.

## Decisão

- O workflow `mutation.yml` roda toda noite e falha abaixo de **90%** no backend (`./gradlew pitest -PmutationThreshold=90`) e no front (`npm run mutation`, com `thresholds.break` 90 em `frontend/stryker.config.json`; o Stryker não aceita o piso pela linha de comando).
- Só os testes sem Spring entram na conta: no backend, os marcados com `@Tag("unit")` (o `BoundariesTest` exige a marca); no front, o Vitest de `frontend/tests`.
- Alvo: `erp.*.domain` e `erp.shared.kernel` no backend; `src/*/domain` no front.
- Exclusão no Pitest: só o mutante "removed call to `Intrinsics.checkNotNullExpressionValue`", descartado pelo `PlatformNullCheckFilter` (`src/mutationFilter`, ligado ao Pitest pela configuração `pitest` do Gradle). É a checagem que o compilador Kotlin insere quando um valor vindo de código Java entra num tipo não nulo; removê-la não muda o resultado de nenhuma regra, então o mutante é equivalente. Eram 72 de 1.456 na medição sem filtro.
- A primeira versão usava `avoidCallsTo("kotlin.jvm.internal")`. Ela vale por linha: escondia todo mutante de qualquer linha que tivesse uma dessas chamadas, 247 ao todo, inclusive limites e condições de regra. O `!!` (`Intrinsics.checkNotNull`) continua na conta, porque ali a checagem é uma decisão de quem escreveu.
- Os modelos de leitura do domínio são cobertos pelo `DomainJsonContractTest`: ele monta cada classe de dados com valores de exemplo e compara o JSON com `src/test/resources/contract/domain-json.txt`. Renomear, remover ou recalcular uma propriedade muda o retrato, e a mudança precisa ser aceita de propósito (apagar o arquivo e rodar o teste de novo).

## Números em 02/12/2026

- Backend: 1.335 de 1.401 mutantes mortos (**95,3%**), com o filtro preciso; força dos testes 97%, linhas dos alvos 99%. Dos mortos, 35 são por tempo esgotado (laço que não termina depois da mutação); sem eles seriam 92,8%.
- Front: 1.477 de 1.488 (**99,3%**, contando 2 por tempo esgotado).
- O número anterior do backend, 94,1% (1.114 de 1.184), foi medido com o `avoidCallsTo` e escondia 247 mutantes; não é comparável com o atual.
- As duas medições rodam sozinhas na máquina. Outra suíte em paralelo transforma lentidão em mutante morto por tempo esgotado (46 numa rodada feita junto com o Vitest).

## Sobreviventes conhecidos

Backend (66: 37 vivos e 29 sem cobertura), por tipo:
- Condições (28): código de funções `inline` do Kotlin (`forEachIndexed`, `any`, `firstOrNull`, `ensure*` de `DomainError.kt`), que o compilador copia para quem chama, deixando a cópia original sem cobertura, e limites de regra de verdade em `Permissions.kt`, `Administration.kt`, `Publication.kt`, `Parts.kt` e `Ledger.kt`; os dois grupos não foram separados um a um, e cada novo teste de regra deve tentar matar os do segundo.
- Retornos (18): getters de `value class` (`PlantId.value`, `GroupId.value`, `Reason.text`), em que o valor circula desembrulhado e o getter não é chamado; getters de `PersonInput`, que chegam só pela desserialização da API e são cobertos na integração, fora da conta; e listas vazias equivalentes em `Permissions.kt`.
- `!!` (8): `Intrinsics.checkNotNull` em valores que os testes nunca entregam nulos.
- `throwIndexOverflow` (8): proteção do `forEachIndexed` contra mais de 2³¹ itens.
- Outros (4): liberação de recurso em `PhotoContent.kt` (`dispose`, `closeFinally`) e dois incrementos.

Front (10), todos equivalentes:
- `pricing.ts:50` e `:52`: `amount < 0n` virando `<= 0n` só muda com zero, e `-0n` é igual a `0n`.
- `pricing.ts:106` e `:107`: `price !== null` virando `true` é redundante, porque com preço nulo as taxas e o líquido já saem nulos.
- `administration.ts:129`: o texto vazio em `setAllowed` pode virar qualquer outro que não seja `allow` ou `deny`, e a regra é removida do mesmo jeito.
- `dashboard/domain/access.ts:17` e `:28`: só mudariam com uma ação chamada "Stryker was here", que não existe.
- `indicators.ts:40`: `/[^\p{L}\p{N}]+/u` contra `/[^\p{L}\p{N}]/u` só difere em textos vazios, que não têm cor.
- `decimal.ts:13`: `text !== null` virando `true` cai em `/[1-9]/.test("null")`, falso, e o resultado continua nulo.
- `materialFile.ts:83`: o padrão `?? []` nunca é usado, porque todo código já está em `occurrences` antes de `classify`.

## Consequências

- Uma regra nova sem teste unitário que a quebre derruba o placar e o workflow noturno.
- O piso fica abaixo do número atual para absorver mutantes equivalentes de código novo; subir o número não exige mudar o piso.
- Mudanças nos modelos do domínio aparecem como diferença no retrato JSON, revisada no PR.
