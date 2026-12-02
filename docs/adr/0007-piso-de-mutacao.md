# 0007: piso de 90% de mutação no domínio

Data: 02/12/2026. Situação: aceita.

## Contexto

A cobertura de linhas diz que um teste passou pelo código, não que ele perceberia uma mudança nas regras. O teste de mutação altera o código do domínio (troca `<` por `<=`, nega uma condição, devolve nulo) e conta quantas alterações a suíte unitária mata. Os primeiros números eram 68% no backend (Pitest) e 72,3% no front (Stryker), com piso de 60% no CI.

## Decisão

- O workflow `mutation.yml` roda toda noite e falha abaixo de **90%** no backend (`./gradlew pitest -PmutationThreshold=90`) e no front (`npm run mutation`, com `thresholds.break` 90 em `frontend/stryker.config.json`; o Stryker não aceita o piso pela linha de comando).
- Só os testes sem Spring entram na conta: no backend, os marcados com `@Tag("unit")` (o `BoundariesTest` exige a marca); no front, o Vitest de `frontend/tests`.
- Alvo: `erp.*.domain` e `erp.shared.kernel` no backend; `src/*/domain` no front.
- Exclusão no Pitest: chamadas a `kotlin.jvm.internal` (`avoidCallsTo`). São as checagens de nulo que o compilador Kotlin insere em parâmetros e retornos; removê-las não muda o comportamento observável, então os mutantes são equivalentes. Eram 90 de 1.431.
- Os modelos de leitura do domínio são cobertos pelo `DomainJsonContractTest`: ele monta cada classe de dados com valores de exemplo e compara o JSON com `src/test/resources/contract/domain-json.txt`. Renomear, remover ou recalcular uma propriedade muda o retrato, e a mudança precisa ser aceita de propósito (apagar o arquivo e rodar o teste de novo).

## Números em 02/12/2026

- Backend: 1.114 de 1.184 mutantes mortos (**94,1%**), depois do rebase sobre o cadastro de setores; força dos testes 97%.
- Front: 1.477 de 1.488 (**99,3%**, contando 2 por tempo esgotado).

## Sobreviventes conhecidos

Backend (65), por tipo:
- Código de funções `inline` do Kotlin (`forEachIndexed`, `any`, `firstOrNull`, `ensure*` de `DomainError.kt`): o compilador copia o corpo para quem chama, e o Pitest marca a cópia original como sem cobertura.
- Getters de `value class` (`PlantId.value`, `GroupId.value`, `Reason.text`): o valor circula desembrulhado e o getter não é chamado.
- `PersonInput`, `ProfileInput`, `TeamInput`: chegam só pela desserialização da API e são cobertos pelos testes de integração, fora da conta.
- Alguns limites de regra restantes em `Permissions.kt`, `Parts.kt`, `Ledger.kt` e `Publication.kt`. Cada novo teste de regra deve tentar matá-los.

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
