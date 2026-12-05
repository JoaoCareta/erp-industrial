# QA da modularização, 05/12/2026

Fase 3 de [plano-modularizacao.md](../plano-modularizacao.md): prova de que o sistema repartido em módulos do Gradle e em pacotes do npm se comporta como a base. A base é o código de `733ddd8`, medido em [linha-de-base.md](modularizacao/linha-de-base.md). A ponta medida é `418c382`, na branch do PR #40.

Os doze passos passaram. As diferenças encontradas estão explicadas em [Exceções declaradas](#exceções-declaradas), e cada uma foi revisada antes de seguir.

## Resultado por passo

| Passo | Comando | Resultado | Evidência |
|---|---|---|---|
| E1. Inventário de testes | `scripts/verify.ps1 -Stage All -Base 59da086` (roda `inventory.py --check` no fim) | "Inventário de testes completo", sem falta e sem `skipped` | log do All, `EXIT=0` |
| E2. Retrato do sistema | `SystemPortraitTest`, no estágio Integration do All | igual à base, menos as 8 linhas da Tarefa 2.3 (5 `bean|`, 3 `class|`) | [Exceções](#exceções-declaradas), item 1 |
| E3. Retrato HTTP | teste do retrato HTTP, no All | idêntico, byte a byte | log do All |
| E4. Retrato das telas | `e2e/portrait.spec.ts` (admin, operador, lider, regional, gerente-birigui) | `ui-portrait.json` sem mudança; "1 passed" | log do All |
| E5. Mapa de comportamento | `python scripts/behavior_map.py`, no All | "Mapa de comportamento completo": 0 lacunas, provas aprovadas nesta execução | log do All |
| E6. Mutação | `./gradlew pitest -PmutationThreshold=90` e `npm run mutation`, sozinhos na máquina | todos os módulos ≥ 90% e iguais à nota da Tarefa 1.5 | [Mutação](#mutação) |
| E7. Cobertura | `coverage.py`, no All | todos os contextos ≥ 90% de linhas e ramos; queda de proporção em 3 contextos, sem ramo novo descoberto | [Cobertura](#cobertura) |
| E8. Banco | `database_compare.py snapshot schema` na pilha nova e `diff` contra `base/schema.json`; upgrade de `origin/master` no All | "0 diferença(s)"; upgrade verde (pilha `restore-db`/`restored-api`) | [E8 e E9](#e8-e9-e-e10) |
| E9. Artefato | `python scripts/compare_install.py --base base/jar-entries.txt --base-libs base/lib-jars.txt --accept …` sobre `installDist`; API subida por `/app/bin/erp-industrial` | 0 divergência além das 3 entradas aceitas; `/api/ready` 200 | [E8 e E9](#e8-e9-e-e10) |
| E10. Partida e memória | 10 partidas pareadas, base e ponta alternadas | ponta 0,6% mais rápida e 0,6% mais leve na mediana | [E10](#e8-e9-e-e10) |
| E11. Sonar | `scripts/ncloc.py` nos arquivos versionados da base e da ponta; quality gate do PR | +21 linhas de Kotlin e +1 de TypeScript, todas revisadas; gate aprovado com 0 issue nova e 98,3% de cobertura no código novo | [Sonar](#sonar) |
| E12. Ensaio manual | navegador do app na pilha local com a demonstração | todas as telas abrem para cada perfil; uma escrita por contexto confirmada | [Ensaio manual](#ensaio-manual) |

## Mutação

Pitest por módulo, igual à coluna "Depois" da Tarefa 1.5: kernel 94,44%, access 99,43%, engineering 95,65%, stock 94,37%, production 97,87%, purchasing 100%, planning 96,74%, outsourcing 98,55%, costs 95,28%, sales 100%, dashboard 100%.

A primeira medição da produção deu 97,02%, abaixo da base, porque o `StageProjection.inSector` (ver item 5 das exceções) não tinha teste. O teste `inSectorNeedsAResolvedSectorThatPassesTheCheck` levou a produção de volta a 230/235 (`418c382`).

Stryker por pacote: access 99,59% (base 84,02%, subiu na Tarefa 1.5), costs 98,23%, dashboard 97,99%, engineering 99,74%, outsourcing 100%, planning 99,15%, production 99,46%, sales 100%, shared 96,43%, stock 97,06%. Fora o access, todos iguais à base.

## Cobertura

Linhas e ramos cobertos/total na ponta. As linhas descobertas são as mesmas da base em todos os contextos.

| Contexto | Linhas | Ramos | Base (ramos) |
|---|---|---|---|
| backend/acesso | 1423/1439 | 763/797 | 763/797 |
| backend/compras | 191/195 | 66/68 | 66/68 |
| backend/custos | 538/539 | 324/332 | 318/326 |
| backend/engenharia | 533/534 | 249/254 | 249/254 |
| backend/estoque | 764/764 | 186/190 | 186/190 |
| backend/fundacao | 196/198 | 140/140 | 134/136 |
| backend/painel | 218/218 | **89/92** | 93/96 |
| backend/planejamento | 273/273 | **153/157** | 157/161 |
| backend/producao | 996/998 | **382/398** | 384/400 |
| backend/terceiros | 396/398 | 193/198 | 193/198 |
| backend/vendas | 309/309 | 113/116 | 113/116 |
| frontend/* | iguais à base (acesso ganhou 1 linha coberta: 867/880) | iguais à base | — |

Nos três contextos em negrito, a proporção de ramos caiu, mas o número de ramos descobertos ficou igual (3, 4 e 16). Caiu o total: código que saiu do contexto ou virou chamada a outro módulo. No planejamento, a validação do FC1 foi para `Reason.of` na fundação, que passou de 134/136 para 140/140. O usuário aceitou essa queda como exceção em 05/12.

## E8, E9 e E10

**E8.** `database_compare.py diff` do esquema criado do zero contra [schema.json](modularizacao/base/schema.json): `0 diferença(s)`. O upgrade a partir de `origin/master` roda no estágio All, que restaura o banco antigo e sobe a API nova sobre ele: verde.

**E9.** O `compare_install.py` reprova uma entrada nova, uma entrada que falta, um arquivo em dois jars e uma biblioteca nova ou que falta. Ele ignora `META-INF/MANIFEST.MF` e o `META-INF/*.kotlin_module` de cada jar, e exige exatamente um `kotlin_module` por jar do ERP. Resultado: 23 jars do ERP e as 70 bibliotecas da base, com 0 divergência além das 3 entradas da Tarefa 2.3 passadas em `--accept`. Na pilha de verificação, a API subiu pelo `/app/bin/erp-industrial` do `installDist`, e não pelo `java -cp` do Compose. O processo 1 do contêiner foi `java -classpath /app/lib/erp-industrial.jar:… erp.ApplicationKt`, e `/api/ready` respondeu 200.

**E10.** A primeira medida, com 3 partidas só da ponta, deu mediana de 7,039 s contra 6,201 s da base (+13,5%). A diferença era o estado da máquina: a base fora medida em outra hora. A base foi então reconstruída em `733ddd8` numa pasta à parte, e as duas foram medidas alternadas, 5 + 5 partidas de cada em duas rodadas:

| | Mediana da partida | Mediana da memória |
|---|---|---|
| Base (`733ddd8`) | 6,523 s | 294,1 MiB |
| Ponta | 6,483 s | 292,2 MiB |
| Diferença | −0,6% | −0,6% |

## Sonar

O `ncloc` da linha de base (33651 linhas em 407 arquivos de Kotlin) contou também `build/upgrade`, uma cópia do código antigo que só existe na máquina. Medido só nos arquivos versionados (`git archive` + `scripts/ncloc.py`):

| Linguagem | Base (`733ddd8`) | Ponta | Diferença |
|---|---|---|---|
| Kotlin | 135 arquivos, 11121 | 137 arquivos, 11142 | +2 arquivos, +21 |
| TypeScript | 166 arquivos, 19129 | 166 arquivos, 19130 | +1 |

Cada linha a mais foi revisada:

- `ErpSchema.kt` (+13) e `PlatformSchema.kt` (+9) são novos, e `Migrations.kt` perdeu 5 linhas: Tarefa 2.3, a lista de migrações passou para cada banco;
- `ChannelServices.kt` +2: FC2, salvar um canal sem mudança não grava evento;
- `PlanningController.kt` −2: FC1, a validação foi para `Reason.of`;
- `Web.kt` +2: F0-B1, a mensagem corrigida;
- `ProductionApi.kt` +1 e `StageProjection.kt` +1: `StageSectors.allows` e `inSector` (item 5 das exceções);
- `navigation.ts` +1: a correção pedida pelo Sonar na Fase 2.

O quality gate do PR #40 passou com 0 issue nova e 98,3% de cobertura no código novo.

## Ensaio manual

Pilha local de verificação (`stack-up.ps1`, porta 18081) com a demonstração, no navegador do app, só com as contas de demonstração do `infra/realm.json`.

**admin, unidade Mundo Eduk.** As 13 telas abriram. Uma escrita por contexto:

| Contexto | Ação | Resposta |
|---|---|---|
| Engenharia | família QA-FAM, unidade QAPL, matéria-prima QA-MDF, peça QAPC, produto QAP com ficha (Tampo QA com corte em 5 min/kit e 1 QA-MDF por kit) | ficha "Produto QA · V1" publicada |
| Compras | compra de 10 QAPL a R$ 50,00 | "Registro confirmado." |
| Estoque | entrada de 5 QAPL | "Movimento registrado."; saldo de 10 para 15 |
| Custos | canal WhatsApp habilitado | "Habilitado" |
| Acesso | setor "Embalagem" | "Alterações confirmadas." |
| Produção | OS-0001 de 2 kits, liberada | "Reserva confirmada"; 2 QAPL reservados |
| Planejamento | inventário inicial de 4 Tampo QA; simulação de reposição | "Registro confirmado."; capacidade de 0 para 4 kits |
| Terceiros | remessa da montagem por kit da OS-0001, 2 kits a R$ 3,50 | "Remessa registrada." |
| Vendas | inventário inicial de 3 kits; venda de 1 kit a R$ 120,00 pelo WhatsApp | "Registro confirmado." nas duas; disponível 2 |

A remessa por peça foi recusada com "Cadastre o material Tampo QA antes de enviar a peça ao terceiro". É a regra C4, já no mapa ([terceiros.md](../comportamento/terceiros.md)) e testada em `OutsourcingRulesTest` e `ProductionOrderTest`.

**Outros perfis.** Iguais ao retrato das telas da base:

| Perfil | Telas |
|---|---|
| operador | "Nenhuma unidade liberada" |
| lider | Equipe de Corte, só a própria pessoa |
| lider-birigui | Equipe de Corte de Birigui |
| lider-aracatuba | Equipe de Corte de Araçatuba |
| regional | "Escolha uma unidade" (Araçatuba, Birigui); em Birigui: Equipe, Engenharia, Estoque, Kanban, Ordens de produção |
| gerente-birigui | Equipe, Painel do turno, Terceiros, Vendas, Engenharia |

Nenhuma tela mostrou "Acesso negado" nem erro. A pilha foi derrubada com `down -v` no fim.

## Exceções declaradas

1. **Tarefa 2.3:** as listas de migração passaram para `ErpSchema` e `PlatformSchema`. Isso traz 5 linhas `bean|` e 3 `class|` no retrato do sistema, e 3 entradas novas no jar (`erp/ErpSchema.class`, `erp/access/adapters/persistence/PlatformSchema.class`, `erp/shared/adapters/persistence/Migrations$special$$inlined$sortedBy$1.class`), aceitas no E9.
2. **Correções da Fase 0** decididas pelo usuário: F0-B1 (mensagem), FC1 (`Reason.of`) e FC2 (salvar canal sem mudança). Elas mudam comportamento de propósito e estão em [estranhezas.md](modularizacao/estranhezas.md).
3. **Teste instável corrigido:** `access.spec.ts` "setor e suspensão com o mesmo token". No Docker do Windows, a resposta à releitura no foco às vezes fica retida no repasse da porta. O teste agora espera até 15 s, cobrindo a releitura de 10 s que o `AppShell` já faz (`ef1d029`).
4. **Um `kotlin_module` por jar:** cada módulo do Kotlin gera o próprio `META-INF/<módulo>.kotlin_module`, que o jar único não tinha. O `compare_install.py` exige exatamente um por jar do ERP.
5. **`StageSectors.allows` e `StageProjection.inSector`:** com um módulo por contexto, o Sonar passou a ler cada módulo sozinho e acusou 3 falsos positivos (S6619) na checagem de nulo entre módulos. A checagem foi para dentro de `StageSectors.allows`. As chamadas usam lambdas, e não referências de função, para o retrato do sistema não ganhar classes sintéticas (`450b522`).
6. **Cobertura de ramos (E7):** a proporção caiu no painel, no planejamento e na produção, com os mesmos ramos descobertos. Aceita pelo usuário em 05/12.
7. **Caminho do JaCoCo no Sonar:** o Sonar resolve caminho relativo a partir da pasta de cada módulo, por isso o `verify.yml` passa o caminho absoluto do relatório.
8. **`ncloc` da linha de base** recontado só nos arquivos versionados (seção [Sonar](#sonar)).
