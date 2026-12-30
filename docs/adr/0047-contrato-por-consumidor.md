# 0047: o contrato guarda só o que outro contexto usa

Data: 30/12/2026. Situação: aceita. Completa o [ADR 0012](0012-modulos-por-contexto.md) e segue, para os outros tipos, o que o [ADR 0025](0025-fato-sem-consumidor-fica-na-aplicacao.md) decidiu para os fatos.

## Contexto

O `-api` de um contexto tem teto de 250 linhas de código ([ADR 0013](0013-harness-confere-o-comportamento.md)), e a `production-api` tinha chegado a 253. Dez dos tipos dela, os da execução da OS, só a própria Produção usava. O tipo publicado sem consumidor prende o dono, que não o muda à vontade, e gasta o espaço do que os outros contextos leem.

## Decisão

- A declaração de topo de um `-api` é importada por outro contexto, ou é citada por outra que é. A que ninguém de fora alcança mora no módulo dono. O `erp:app`, que só monta os módulos, e os testes não contam como uso.
- O fato (`PlantEvent`) segue o ADR 0025 e fica fora desta regra.
- A execução da OS (`Execution`, `PieceProgress`, `StageProgress`, `StageStartView`, `MaterialProgress`, `PlannedMaterial`, `PreviewField`) e o apontamento (`StageReport`, `Consumption`, `ExcessDestination`) passam ao `domain` da Produção, que faz as contas com eles. `RouteSector` passa à `application` da Engenharia, e o teto de linhas da ficha fica só em `SheetLimits.LINES`.
- O campo da execução que não vai escrito quando não se aplica é declarado por mix-in no `ProductionJson`, como o [ADR 0048](0048-dominio-sem-biblioteca-de-fora.md) pede.

## Consequências

- Nenhuma rota, consulta ou resposta muda: é troca de lugar. A `production-api` fica com 167 linhas.
- O tipo volta ao `-api` no dia em que outro contexto precisar dele, no mesmo PR que cria o uso.
- `ModuleGraphTest.contractsHoldOnlyWhatOthersUse` protege a decisão, com o caso errado no `HarnessSelfTest`. `ExecutionJsonTest` fixa os campos que aparecem e os que somem em cada tipo da execução.
- A regra lê o texto: conta como uso o nome citado no corpo de uma declaração, mesmo num método que nenhum contexto chama.

## Justificativa na documentação

O que conta como uso é decisão do projeto. A documentação sustenta o mecanismo.

- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): o tipo que aparece na assinatura pública (parâmetro, genérico, supertipo) faz parte do contrato de quem compila contra o módulo, e o que só aparece dentro dele, não. É por isso que o tipo citado por outro publicado fica, e o que ninguém alcança sai.
- [Jackson: mix-ins](https://github.com/FasterXML/jackson-docs/wiki/JacksonMixInAnnotations): a anotação do mix-in é ligada ao tipo pelo nome e pela assinatura do membro. É o que deixa o tipo no domínio, sem anotação, com o mesmo JSON.
