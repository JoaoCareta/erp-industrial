# Plano de modularização do ERP por contexto

> **Registro.** Este plano já foi executado ou substituído, e os nomes de classe e de arquivo são os da época. O que o ERP faz hoje está no [mapa de comportamento](comportamento/), e as decisões que valem, nos [ADRs](adr/README.md); onde este texto disser outra coisa, valem eles.

> **Para quem executa:** use `superpowers:subagent-driven-development` (recomendado) ou `superpowers:executing-plans`, tarefa por tarefa. Os passos usam caixas (`- [ ]`) para acompanhar o andamento.

**Objetivo:** primeiro aplicar as correções aprovadas no mapa de comportamento (Fase C). Depois, transformar o projeto Gradle único e o front em módulos que seguem os contextos do DDD, com o compilador e a resolução de pacotes garantindo as fronteiras, sem mudar nenhum comportamento em relação à ponta da Fase C, e provar essa equivalência antes de abrir o PR.

**Arquitetura:** cada contexto vira dois módulos: `<contexto>-api`, com o contrato, e `<contexto>`, com `domain`, `application` e `adapters`. Um módulo de implementação só enxerga outros contextos pelos módulos `-api` deles. A plataforma (`kernel`, `persistence`, `web`, `access`) não depende de nada do industrial. Só o `erp:app` junta tudo e sobe a aplicação. Os pacotes não mudam: o trabalho é mover arquivos, não reescrever código.

**Stack:** Gradle 9.1.0 (wrapper), Kotlin 2.3.20, JVM alvo 21, Spring Boot 4.0.10, Flyway, MariaDB 11.8.10, JUnit 5, ArchUnit 1.4.1, Pitest 1.30.2, JaCoCo 0.8.14, Playwright; no front, React com Vite, Vitest, Stryker e workspaces do npm.

**Base:** pedido do usuário em 04/12/2026 ("modularizar tudo", mapear todo o comportamento antes e provar que nada mudou antes do PR); R1 de `Lufan Financeiro/docs/erp/03-opcao-c-refatoracoes-no-erp.md`; [AGENTS.md](../AGENTS.md) (padrão 10/10); [ADR 0011](adr/0011-migracoes-por-modulo.md).

## Estado em 04/12/2026 (leia antes de começar)

Já existe, sem commit, na cópia de trabalho do repositório principal (que está na branch `feature/corte-migracoes`, do PR #38):

- este plano;
- o mapa de comportamento em rascunho: `docs/comportamento/README.md`, os 11 arquivos por contexto e `telas-producao.md` (estrutura das telas de produção, só leitura, sem dados de cliente). Cobre as 112 rotas, com 71 itens marcados `**sem prova**` e 44 `**estranho:**`;
- `docs/qa/modularizacao/estranhezas.md`: os 42 achados explicados e, no fim, a seção "Decisões do usuário (04/12/2026)", que é a fonte da Fase C. Nenhuma decisão está pendente.

O primeiro passo é criar `feature/correcoes-mapa` a partir do master atualizado e comitar esses arquivos nela, num commit `Mapa de comportamento e decisões das estranhezas`. **Nada disso é comitado em `feature/corte-migracoes`.**

O `behavior_map.py`, os retratos e o inventário de testes ainda não existem: nascem nas Fases 0 e 1.

As decisões também estão nas memórias `modularizacao-decisoes` e `estranhezas-decisoes`. Se o plano e `estranhezas.md` divergirem, vale `estranhezas.md`; pare e pergunte ao usuário.

## Restrições globais

- Começa só depois do merge do PR #38 (corte das migrações) e do deploy do corte em produção. Nenhum outro PR aberto pode tocar `src/` ou `frontend/src/`, porque a mudança move todos os arquivos.
- **Duas branches empilhadas, um PR só** (decisão de 04/12/2026; ver a Fase C):
  1. `feature/correcoes-mapa` sai do master. Recebe as correções aprovadas em `docs/qa/modularizacao/estranhezas.md` e é validada inteira localmente. **Não vira PR e não tem deploy próprio.**
  2. `feature/modularizacao` sai da ponta de `feature/correcoes-mapa`. Recebe as Fases 0 a 4 e é a única que vira PR, com auto merge (merge commit). As correções chegam à produção junto com a modularização, num único deploy.
- Um commit por tarefa. As correções ficam em commits próprios, antes do primeiro commit que move arquivos.
- Execução por subagentes, **no máximo 3 ao mesmo tempo**.
- Tudo é validado localmente antes do push: os quatro estágios do `verify.ps1`, um de cada vez. Nada é aberto nem alterado em produção para levantar comportamento; a demonstração local tem as mesmas telas.
- A Fase C muda comportamento de propósito, só o que `estranhezas.md` aprovou. A partir da Fase 0, em `feature/modularizacao`, nenhum pacote, classe, rota, permissão, tabela, migração ou texto de tela muda de nome. A única mudança de código de produção nessa branch é a da Tarefa 2.3 (`SchemaModule`), e o retrato do sistema mostra que ela não altera o comportamento.
- Em `feature/modularizacao`, sem migração nova. A Fase C pode criar migração em `db/platform` ou `db/erp`, só a que uma correção exigir, seguindo o ADR 0011. `db/erp` continua um histórico só; dividir por contexto seria um novo corte, e a regra M10 do ADR 0011 só permite isso com ADR.
- O artefato continua `bin/erp-industrial` e `lib/erp-industrial.jar` (`deploy_release.py` e `upload_release.py` exigem esses nomes).
- Os estágios do `verify.ps1` rodam um de cada vez. E2E e Operations rodam no painel de Terminal (JDK 25 lá).
- Padrão 10/10 inteiro: nunca `!!`, dinheiro `Money` com duas casas, nada de `NOSONAR` ou `eslint-disable`, teste antes do código, piso de 90% de mutação no domínio, pelo menos 90% de linhas e branches por módulo.
- Antes de usar um plugin ou recurso do Gradle (agregação do JaCoCo, `java-library`, lock por projeto, Pitest por subprojeto, comportamento de filtro sem teste), confira a versão resolvida e a documentação oficial dela, e registre em `docs/versoes.md`.

## Foco de revisão

Estas são as cinco falhas mais prováveis que nenhuma suíte atual pega. Cada uma tem uma tarefa que a prende:

1. **O teste de um módulo deixa de rodar e o build fica verde** (filtro, tag ou módulo sem `test`). Quem pega: inventário de testes (Tarefa 1.6), que compara o conjunto exato `Classe#método` aprovado.
2. **Um bean ou rota some porque um módulo ficou fora do classpath do `erp:app`.** A aplicação sobe sem aquela rota. Quem pega: retrato do sistema (Tarefa 0.2), que lista rotas, beans e ouvintes.
3. **Um recurso não é achado em tempo de execução** (`db/platform`, `db/erp`, `db/callback`, `seed/demo`, `application.properties`). Quem pega: o retrato do sistema (seção `flyway`) e a comparação do conteúdo dos jars (Tarefa 3.1, passo E9).
4. **O pacote de deploy muda de forma** (nome do jar, classpath do script `bin/`, pasta de instalação). Quem pega: o teste de deploy com vários jars (Tarefa 2.12) e o ensaio do `installDist` (E9).
5. **A nota de mutação ou a cobertura de um módulo cai, escondida pelo agregado.** Um mutante do kernel morto hoje por um teste de Custos deixa de contar. Quem pega: a simulação por módulo antes de mover (Tarefa 1.5) e o piso por módulo (E6, E7).

---

## Mapa dos módulos

| Pasta | Projeto Gradle | Pacotes | Depende de (medido pelos `import` de hoje) |
|---|---|---|---|
| `platform/kernel` | `:platform:kernel` | `erp.shared.kernel` | nada |
| `platform/persistence` | `:platform:persistence` | `erp.shared.adapters.persistence` + `db/callback` | kernel |
| `platform/web` | `:platform:web` | `erp.shared.web` | kernel, persistence (`Readiness` usa `Migrations`) |
| `platform/access-api` | `:platform:access-api` | `erp.access.api` | kernel |
| `platform/access` | `:platform:access` | `erp.access.{domain,application,adapters}` + `db/platform` | access-api, kernel, web, persistence |
| `erp/engineering-api` | `:erp:engineering-api` | `erp.engineering.api` | kernel |
| `erp/engineering` | `:erp:engineering` | resto de `erp.engineering` | engineering-api, access-api, plataforma |
| `erp/stock-api` | `:erp:stock-api` | `erp.stock.api` | engineering-api, kernel |
| `erp/stock` | `:erp:stock` | resto de `erp.stock` | stock-api, engineering-api, access-api, plataforma |
| `erp/production-api` | `:erp:production-api` | `erp.production.api` | kernel |
| `erp/production` | `:erp:production` | resto | production-api, stock-api, engineering-api, access-api, plataforma |
| `erp/purchasing-api` | `:erp:purchasing-api` | `erp.purchasing.api` | kernel |
| `erp/purchasing` | `:erp:purchasing` | resto | purchasing-api, stock-api, access-api, plataforma |
| `erp/planning-api` | `:erp:planning-api` | `erp.planning.api` | stock-api, kernel |
| `erp/planning` | `:erp:planning` | resto | planning-api, stock-api, engineering-api, production-api, access-api, plataforma |
| `erp/outsourcing-api` | `:erp:outsourcing-api` | `erp.outsourcing.api` | kernel |
| `erp/outsourcing` | `:erp:outsourcing` | resto | outsourcing-api, production-api, stock-api, engineering-api, access-api, plataforma |
| `erp/costs-api` | `:erp:costs-api` | `erp.costs.api` | kernel |
| `erp/costs` | `:erp:costs` | resto | costs-api, production-api, engineering-api, purchasing-api, stock-api, access-api, plataforma |
| `erp/sales-api` | `:erp:sales-api` | `erp.sales.api` | kernel |
| `erp/sales` | `:erp:sales` | resto | sales-api, costs-api, stock-api, engineering-api, access-api, plataforma |
| `erp/dashboard` | `:erp:dashboard` | `erp.dashboard` (não tem `api`) | planning-api, production-api, outsourcing-api, access-api, plataforma |
| `erp/app` | `:erp:app` | `erp.Application` + `application.properties`, `db/erp`, `seed/demo` | todos os módulos de implementação |
| `tools/mutation-filter` | `:tools:mutation-filter` | `erp.mutation` (Java, hoje em `src/mutationFilter`) | `pitest-entry` |
| `build-logic` | build incluído | plugins de convenção `erp.kotlin`, `erp.spring`, `erp.app` | — |
| `frontend/packages/<contexto>` | pacote npm `@erp/<contexto>` | `frontend/src/<contexto>` de hoje | ver a Tarefa 2.13 |
| `frontend/packages/shared` e `frontend/packages/app` | `@erp/shared`, `@erp/app` | `frontend/src/shared`; shell (`main.tsx`, menu, páginas) | `app` depende de todos |

"Plataforma" nessa tabela quer dizer kernel, web e persistence, conforme o código usa. A Tarefa 2.1 confere que a dependência declarada é igual à usada.

**Regras de dependência** (verificadas pelo `ModuleGraphTest`, Tarefa 2.1):

- **D1.** Nenhum módulo `platform:*` depende de `erp:*`.
- **D2.** Um módulo de implementação chega a outro contexto só pelo `-api` dele.
- **D3.** Um `-api` depende só do kernel e de outros `-api`, e não tem Spring.
- **D4.** Só o `erp:app` depende de módulos de implementação.
- **D5.** A dependência declarada no `build.gradle.kts` é exatamente a que os `import` usam: nem sobra, nem falta.
- **D6.** Cada módulo tem código e só os pacotes da tabela.

`domain` continua sem módulo próprio. A regra "domain não conhece Spring" segue no `BoundariesTest.layersPointInward`.

**Fora do escopo:**

- R2 do Financeiro (tirar o vocabulário industrial do kernel).
- Troca de repositório.
- Dividir `db/erp` por contexto.
- Corrigir, na branch da modularização, qualquer comportamento estranho. As correções aprovadas estão todas na Fase C. Um estranho novo achado durante as Fases 0 a 3 é fixado por teste como está, entra em `estranhezas.md` e vai para o usuário; não é corrigido aqui.

---

## Fase C — Correções aprovadas (branch `feature/correcoes-mapa`, sem PR)

Fonte: a seção "Decisões do usuário" de [estranhezas.md](qa/modularizacao/estranhezas.md). Cada correção segue a receita: primeiro o teste do comportamento novo, depois o código, e o mapa de comportamento é atualizado. Um commit por item (`B1`, `C4`…).

- [ ] **C.1:** correções de tela e texto (B1, B2, B9 a B11, B13 a B18).
- [ ] **C.2:** dado e cálculo (B4 a B8), contrato (B19 a B23, com `openapi.json` e `schema.d.ts`) e as remoções do catálogo (A1/C13, C1, C2, C3), com migração própria em `db/platform` quando uma chave gravada sair (regras do ADR 0011).
- [ ] **C.3:** autorização: B3 (`orders.correct.unit`), A2 (anotação no saldo), A6/C12 (`?revision=` nos `DELETE`) e C5 (taxa R$/hora só com `costs.write`; simular nunca grava).
- [ ] **C.4:** funcionalidades novas:
  - C4: envio a terceiros só de item cadastrado; peça sem material bloqueia;
  - C6 e C7: botões de correção para o administrador;
  - C8: `channelId` obrigatório;
  - C9 e C10: fatos de preço base e de taxas, e fato de correção do inventário com antes e depois;
  - C11: rascunho visível depois de recarregar, e excluível;
  - B12: a tela excedente do painel atualiza a cada 30 s, com aviso; limite de 10 por pessoa e 200 por fábrica.
- [ ] **C.5:** testes: A4 (`outsourcing.write.unit`) e A5 (tirar as chamadas à suspensão de `JourneyTest#sectorAndSuspension()` e `#scopedRoles()`; os testes ficam, porque provam outras linhas do mapa). A3 não muda nada.
- [ ] **C.6:** validação completa local: os quatro estágios, `pitest -PmutationThreshold=90`, Stryker do front e `coverage.py`, com relatório em `docs/qa/correcoes-mapa-AAAA-MM-DD.md`. A ponta desta branch é a base da Fase 0.

Cada correção atualiza a linha correspondente em `docs/comportamento/` (tira o `**estranho:**`, ajusta a rota ou a permissão e cita o teste novo). Item removido (C1, chaves do catálogo) sai do mapa.

## Fase 0 — Mapa e retratos do que o sistema faz hoje (antes de mover qualquer arquivo)

Inventário medido em 04/12/2026, **antes** da Fase C. A Fase C muda estes números (C1 remove uma tela e uma rota; A1/C13, C2 e C3 tiram chaves do catálogo; C9 e C10 criam fatos; C6, C7 e C11 podem criar rotas). Recontar na ponta da Fase C e usar a recontagem em toda conferência das Fases 0 a 3:

- 112 operações HTTP em 100 caminhos (61 GET, 36 PUT, 8 POST, 5 DELETE, 2 PATCH);
- 57 permissões;
- 26 fatos publicados (`PlantEvent`) e 2 ouvintes;
- 5 tipos de `DomainError`;
- 14 controllers e 81 componentes Spring;
- 1 integração externa (`KeycloakDirectory`);
- 12 entradas de menu no front;
- 18 jornadas E2E e 1 de Operações;
- o catálogo de aceitação (`scripts/acceptance.py`);
- 9 perfis no realm de demonstração.

Os retratos são gerados por teste, comitados e comparados byte a byte, como já acontece com `contract/domain-json.txt`. Se o arquivo não existe, o teste o cria e reprova, pedindo revisão.

### Tarefa 0.1: Determinismo e perfis

**Arquivos:**
- Criar: `src/test/kotlin/erp/portrait/Personas.kt`
- Criar: `src/test/kotlin/erp/portrait/PortraitClock.kt`

**Interfaces:**
- Produz: `enum class Persona(val subject: String?)` com `ANONYMOUS(null)`, `NO_GRANT`, `OPERADOR`, `LIDER`, `REGIONAL`, `GERENTE_BIRIGUI` e `ADMIN`. Os `subject` são as contas do `seed/demo`. `fun Persona.auth(): RequestPostProcessor?` usa o mesmo `jwt()` do `JourneyTest.principal`.
- Produz: `PortraitClock`, um `@TestConfiguration` com um `Clock` fixo em `2026-12-01T12:00:00Z`, que substitui o bean de `Application.clock()`.

- [ ] **Passo 1:** escrever `PersonasTest` (`@SpringBootTest`, tag `portrait`). Para cada perfil, `GET /api/me/context` devolve 200 (ou 401 para `ANONYMOUS`), e o corpo não muda em duas chamadas seguidas.
- [ ] **Passo 2:** rodar só esse teste com o estágio Integration e ver passar.
- [ ] **Passo 3:** commit `Perfis e relógio fixo para os retratos`.

### Tarefa 0.2: Retrato do sistema (estático)

**Arquivos:**
- Criar: `src/test/kotlin/erp/portrait/SystemPortraitTest.kt`
- Criar (gerado): `src/test/resources/contract/system-portrait.txt`

**Interfaces:**
- Produz: o arquivo `system-portrait.txt`, com uma linha por fato, ordenado, em seções:
  - `route|<MÉTODO> <caminho>|<classe>#<método>|auth=<RequiresAction:chave | SignedInRoute | PublicRoute | Authorizer>|unit=<módulo do @UnitRoutes ou ->`
  - `bean|<nome>|<tipo>`, só de tipos em `erp.*`, mais `SecurityFilterChain`, os `Flyway` e o `DataSource`
  - `permission|<chave>`
  - `event|<tipo>` e `listener|<tipo do evento>|<classe>#<método>`
  - `error|<tipo DomainError>|<status HTTP>`
  - `flyway|<ordem>|<módulo>|<location>|<tabela de histórico>|<versão>|<checksum>`
  - `property|<chave>=<valor padrão do application.properties>`, com segredos trocados por `***`
  - `class|<nome qualificado>`, de todas as classes de `erp.*` em produção
  - `resource|<caminho>|<sha256>`, de tudo o que está em `src/main/resources`
- Consome: `PortraitClock` (0.1).

- [ ] **Passo 1:** escrever `systemMatchesTheRecordedPortrait()`. Ela gera o texto a partir de `RequestMappingHandlerMapping`, `ApplicationContext`, `Permission.entries`, ArchUnit (`PlantEvent`, `DomainError`, `@EventListener`/`@TransactionalEventListener`), `Migrations` e do classpath. Compara com `/contract/system-portrait.txt`.
- [ ] **Passo 2:** rodar uma vez (cria o arquivo e reprova). Revisar à mão contra a recontagem da ponta da Fase C: rotas, permissões, eventos, ouvintes e os 3 módulos do Flyway.
- [ ] **Passo 3:** rodar duas vezes seguidas e ver passar nas duas. Se não for estável, a ordem ou um valor variável está vazando: corrigir no gerador, nunca no arquivo.
- [ ] **Passo 4:** commit `Retrato do sistema: rotas, beans, permissões, fatos, Flyway e recursos`.

### Tarefa 0.3: Retrato HTTP (todas as leituras e a matriz de autorização)

**Arquivos:**
- Criar: `src/test/kotlin/erp/portrait/HttpPortraitTest.kt`
- Criar: `src/test/kotlin/erp/portrait/RouteSamples.kt`
- Criar (gerado): `src/test/resources/contract/http-portrait.txt`
- Modificar: `build.gradle.kts`: a suíte `portrait` (`includeTags("portrait")`) e `integration` passa a excluir `portrait`.
- Modificar: `scripts/verify.ps1` e o job `integration` de `.github/workflows/verify.yml`: `-PtestSuite=portrait` roda antes de `integration`, com o banco recém-semeado.

**Interfaces:**
- Produz: `object RouteSamples { val values: Map<String, String>; val skipped: Map<String, String> }`. `values` dá um valor do `seed/demo` para cada variável de caminho (`plant`, `id`, `product`…). `skipped` diz, com o motivo, qual rota fica fora da varredura; toda rota pulada precisa de prova no mapa (0.5).
- Produz: `http-portrait.txt`, uma linha por chamada: `<perfil>|<MÉTODO> <caminho preenchido>|<status>|<sha256 do corpo normalizado>`.

- [ ] **Passo 1:** escrever `everyRouteIsSweptOrExplicitlySkipped()`. Toda rota do retrato do sistema aparece na varredura ou em `RouteSamples.skipped`, e nenhuma chave de `skipped` é rota inexistente.
- [ ] **Passo 2:** escrever `readsAndDenialsMatchTheRecordedPortrait()`. Na ordem:
  1. Todo GET, para todos os perfis.
  2. Toda escrita (PUT, POST, PATCH, DELETE) com corpo `{}`, para todos os perfis.
  
  Hoje o `@RequiresAction` roda num interceptor (`AccessWeb.kt:50`) antes da conversão do corpo. Por isso o retrato registra a decisão de autorização (401/403) sem gravar nada quando o pedido é negado, e um 400 de validação quando é permitido. A rota que autoriza pelo `Authorizer` dentro do método responde 400 antes de decidir: o retrato registra isso igual nas duas versões, e a autorização dela fica provada no mapa (0.5). Uma escrita que aceita `{}` e grava (status 2xx) entra no retrato e conta como comportamento.

  A normalização ordena as chaves do JSON e mais nada. Um campo instável só é normalizado depois de o Passo 4 mostrar a instabilidade, e entra numa lista nomeada no teste.
- [ ] **Passo 3:** gerar e revisar. São perto de (número de rotas) × 7 linhas. Conferir à mão uma amostra de 10 linhas negadas e 10 permitidas contra `menu.ts` e `Permission`.
- [ ] **Passo 4:** rodar o estágio Integration duas vezes, com bancos novos, e ver o retrato idêntico nas duas.
- [ ] **Passo 5:** commit `Retrato HTTP: leituras e matriz de autorização por perfil`.

### Tarefa 0.4: Retrato das telas

**Arquivos:**
- Criar: `frontend/e2e/portrait.spec.ts`
- Criar (gerado): `frontend/e2e/portrait/ui-portrait.json`
- Modificar: `scripts/verify.ps1`: o estágio E2E roda `portrait.spec.ts` primeiro, sozinho, como já faz com `history.spec.ts`.

**Interfaces:**
- Produz: `ui-portrait.json` no formato `{ [perfil]: { menu: string[], pages: { [page]: { headings, buttons, columns, fields } } } }`, com os textos visíveis da estrutura da tela, sem valores de dados.

- [ ] **Passo 1:** escrever o teste `"retrato das telas por perfil"`. Para `admin`, `operador`, `lider`, `regional` e `gerente-birigui`, ele entra, lê o menu e abre cada `page` de `frontend/src/app/menu.ts`. Em cada página registra cabeçalhos, botões, colunas e rótulos de campo, e compara com o JSON. Se o JSON não existe, grava e reprova.
- [ ] **Passo 2:** rodar o estágio E2E duas vezes e ver o JSON estável.
- [ ] **Passo 3:** commit `Retrato das telas por perfil`.

### Tarefa 0.5: Mapa de comportamento

**Arquivos:**
- Completar e conferir (já existem em rascunho, ver "Estado em 04/12/2026"): `docs/comportamento/README.md` e os 11 arquivos por contexto (`plataforma.md`, `acesso.md`, `engenharia.md`, `estoque.md`, `producao.md`, `compras.md`, `planejamento.md`, `terceiros.md`, `custos.md`, `vendas.md`, `painel.md`). `telas-producao.md` é registro de consulta e fica fora da conferência do script.
- Criar: `scripts/behavior_map.py`, `scripts/test_behavior_map.py`.
- Modificar: `scripts/verify.ps1`: no estágio All, `python scripts/behavior_map.py` roda logo depois de `acceptance.py`.

**Interfaces:**
- Formato de cada arquivo:
  - `## Telas e ações`: Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova
  - `## Rotas`: Rota | Autorização | O que faz e regras | Prova
  - `## Regras de negócio`: Regra | Erro e mensagem | Prova
  - `## Fatos publicados`: Fato | Quando | Quem consome | Prova
  - `## Dados`: tabelas, visões e gatilhos do contexto (iguais ao `TableOwnershipTest`)
  - `## Integrações e configuração`

  Rota é `` `GET /api/units/{plant}/stock/...` ``, permissão é `` `stock.read` ``, e prova é `` `Classe#método()` `` (JUnit), `` `arquivo.spec.ts › título` `` (Playwright) ou `` `arquivo.test.tsx › título` `` (Vitest, lido do relatório JUnit do Vitest).
- Produz: `behavior_map.py`, que reprova quando:
  - uma rota, permissão, fato ou `page` do `menu.ts` não aparece em exatamente um arquivo do mapa;
  - um item não tem prova;
  - uma prova citada não passou nos XML de `reports/` e `build/test-results` da execução atual.

  Rotas, permissões e fatos são lidos do `system-portrait.txt`, e as páginas do `menu.ts`.

- [ ] **Passo 1:** escrever `test_behavior_map.py`, com um mapa mínimo e XML de exemplo. Casos: rota sem linha (reprova), prova que não passou (reprova), prova `skipped` (reprova), rota em dois arquivos (reprova), mapa completo (passa).
- [ ] **Passo 2:** implementar `behavior_map.py` até o teste passar.
- [ ] **Passo 3:** completar os 11 arquivos a partir do rascunho, já com as correções da Fase C. Conferir cada linha contra o código da ponta da Fase C. Pode ser em paralelo, até 3 subagentes. Fontes:
  - os controllers;
  - os serviços de `application`;
  - os agregados de `domain`;
  - as telas de `frontend/src/<contexto>`;
  - o `openapi.json`;
  - os testes que já existem;
  - o `acceptance.py`.
  
  Cada ação de tela cita o botão ou campo e a rota que ele chama.
- [ ] **Passo 4:** rodar `verify.ps1` (All) e `python scripts/behavior_map.py`. A saída lista os itens sem prova: são as lacunas da Tarefa 0.6.
- [ ] **Passo 5:** commit `Mapa de comportamento por contexto e conferência automática`.

### Tarefa 0.6: Testes de caracterização para as lacunas

**Arquivos:**
- Testes nos arquivos que já existem no contexto. Se não houver, `src/test/kotlin/erp/<Contexto>CharacterizationTest.kt` (integração) ou uma regra `@Tag("unit")` no teste de regras do contexto.
- Modificar: `docs/qa/modularizacao/estranhezas.md` (já existe, com as decisões), só se aparecer estranho novo.

O rascunho tem 71 lacunas; parte delas ganha teste na Fase C. As que sobrarem são o trabalho desta tarefa. Os testes servem para fixar o comportamento antes de mover arquivos: se a modularização mudar algo, um deles reprova.

- [ ] **Passo 1:** para cada item que o `behavior_map.py` acusou sem prova, escrever o teste que fixa o comportamento da ponta da Fase C. Em seguida, citar o teste no mapa.
- [ ] **Passo 2:** um estranho novo (fora dos 42 já decididos) é fixado como está, entra em `estranhezas.md` com rota, o que acontece, o que se esperaria e o teste, e vai para o usuário. Não é corrigido nesta branch.
- [ ] **Passo 3:** `python scripts/behavior_map.py` termina com 0 lacunas.
- [ ] **Passo 4:** commit `Caracterização das lacunas do mapa`.

### Tarefa 0.7: Linhas de base numéricas

**Arquivos:**
- Criar: `docs/qa/modularizacao/linha-de-base.md`
- Criar (dados): `docs/qa/modularizacao/base/`, com `coverage.json`, `pitest-por-pacote.csv`, `stryker-por-contexto.csv`, `jar-entries.txt`, `lib-jars.txt`, `schema.sql`, `startup.txt` e `sonar.json`.

- [ ] **Passo 1:** rodar `./gradlew pitest -PmutationThreshold=90` sozinho na máquina e extrair do `build/reports/pitest/index.html` a nota por pacote `domain` e pelo kernel. Rodar o Stryker do front e extrair a nota por pasta `frontend/src/<contexto>` (e `shared`) para `stryker-por-contexto.csv`.
- [ ] **Passo 2:** rodar o `verify.ps1` completo e copiar `reports/coverage.json`.
- [ ] **Passo 3:** `installDist`. Listar as entradas do `lib/erp-industrial.jar` (sem `META-INF/MANIFEST.MF`) e os nomes dos jars de terceiros em `lib/`.
- [ ] **Passo 4:** dump do esquema de um banco criado do zero com `database_compare.py`.
- [ ] **Passo 5:** subir a pilha local três vezes e anotar a mediana do `Started ApplicationKt in X seconds` e a memória do contêiner da API (`docker stats --no-stream`).
- [ ] **Passo 6:** anotar o `ncloc` de Kotlin e de TypeScript e o número de arquivos analisados pelo Sonar. Rodar a análise local (ou no CI da branch, sem PR) na ponta da Fase C, porque a análise do master não tem as correções.
- [ ] **Passo 7:** commit `Linha de base: mutação, cobertura, jar, esquema, partida e Sonar`. Registrar o SHA desse commit em `linha-de-base.md`: é a "base" da Fase 3.

---

## Fase 1 — Blindar o harness (ainda num módulo só)

### Tarefa 1.1: Arquivos do repositório nunca vazios

**Arquivos:**
- Criar: `src/test/kotlin/erp/harness/RepoFiles.kt`
- Modificar: `BoundariesTest.kt:223-257`, `TableOwnershipTest.kt:60-127`, `MigrationLayoutTest.kt:14-29`, `PermissionKeysTest.kt:28-39`, `ContractTest.kt:19,37`, `ResponseContractTest.kt:35`, `DomainJsonContractTest.kt:56`.
- Modificar: `build.gradle.kts`: `tasks.test { systemProperty("erp.root", rootDir.path) }`.

**Interfaces:**
- Produz: `object RepoFiles`, com:
  - `val root: File`, lido de `erp.root`; reprova se a propriedade faltar;
  - `fun modules(): List<File>`, que lê os `include(...)` do `settings.gradle.kts` e, sem include, devolve `listOf(root)`;
  - `fun kotlinMain(): List<File>` e `fun kotlinTest(): List<File>`;
  - `fun resource(path: String): File`, que procura o caminho nos `src/main/resources` dos módulos e reprova se achar zero ou mais de um;
  - `fun doc(path: String): File`;
  - `fun packageOf(file: File): String`, que lê a linha `package`. O `TableOwnershipTest.kt:77` passa a descobrir o contexto pelo pacote, não pelo caminho relativo a `src/main/kotlin/erp`.
  
  `kotlinMain()` reprova com `check` se algum módulo fora de `tools/` não tiver nenhum `.kt` em `src/main/kotlin`. As duas listas reprovam se ficarem vazias.

- [ ] **Passo 1:** escrever `RepoFilesTest` (`@Tag("architecture")`):
  - `kotlinMain()` não é vazio e contém `Application.kt`;
  - um `settings` temporário com um módulo sem fonte faz `kotlinMain()` lançar `IllegalStateException`;
  - `resource("db/erp")` acha uma pasta só.
- [ ] **Passo 2:** implementar e ver passar.
- [ ] **Passo 3:** trocar todos os `File("src/...")`, `Path.of("src/...")` e `File("docs/...")` dos testes por `RepoFiles`. Conferir com `grep -rn 'File("src\|Path.of("src\|File("docs' src/test`, que deve sair vazio.
- [ ] **Passo 4:** `./scripts/verify.ps1 -Stage Fast` verde.
- [ ] **Passo 5:** commit `RepoFiles: regra de arquivo nunca passa sobre pasta vazia`.

### Tarefa 1.2: Provas negativas automáticas das regras do harness

**Arquivos:**
- Modificar: `BoundariesTest.kt`, `TableOwnershipTest.kt`, `MigrationLayoutTest.kt`, `PermissionKeysTest.kt`. Cada regra vira uma função `fun <regra>(classes: JavaClasses): List<String>` ou `fun <regra>(files: List<File>): List<String>`, e o `@Test` chama a função com o código real.
- Criar: `src/test/kotlin/erp/harness/HarnessSelfTest.kt` (`@Tag("architecture")`)
- Criar: as classes de exemplo que violam cada regra, com pacote de contexto real e o sufixo `Fixture` (`src/test/kotlin/erp/stock/application/LeakFixture.kt`, por exemplo), porque as regras descobrem o contexto pelo segundo segmento do pacote. Elas ficam só em `src/test`; o `DoNotIncludeTests` as deixa fora da varredura do código real.

- [ ] **Passo 1:** escrever `HarnessSelfTest`, um caso por regra. Cada caso chama a função com o exemplo ruim, importado com `ClassFileImporter().importClasses(...)`, e confere que a lista volta não vazia e cita o exemplo. Exemplos: `noNotNullAssertion` sobre um arquivo temporário com `x!!`; `contextsSeeEachOtherOnlyThroughTheirApi` sobre `erp.stock.application.LeakFixture`, que usa `erp.costs.domain`; `everyRouteDeclaresItsAuthorization` sobre um controller de exemplo sem anotação. Ver reprovar, porque as funções ainda não existem.
- [ ] **Passo 2:** extrair as funções e ver o `HarnessSelfTest` e as regras reais passarem.
- [ ] **Passo 3:** `-Stage Fast` verde.
- [ ] **Passo 4:** commit `Cada regra do harness prova que reprova um exemplo ruim`.

### Tarefa 1.3: Scripts sem entrada vazia e lista única de módulos

**Arquivos:**
- Criar: `scripts/modules.py`, `scripts/test_modules.py`
- Modificar: `scripts/coverage.py`, `scripts/acceptance.py`, `scripts/check_test_results.py`, `scripts/catalog.py`, `scripts/test_code_rules.py`, `scripts/upgrade.ps1`.

**Interfaces:**
- Produz:
  - `modules.py`: `modules() -> list[Path]` (lido do `settings.gradle.kts`; sem include, `[ROOT]`);
  - `main_roots() -> list[Path]`;
  - `junit_reports() -> list[Path]` (`<módulo>/build/test-results/test/TEST-*.xml`);
  - `build_files() -> list[Path]` (todos os `*.gradle.kts`, `build-logic` incluído);
  - `lockfiles() -> list[Path]`.
  
  Cada função lança `SystemExit` quando o resultado fica vazio.
- `coverage.py`: `MODULES` mapeia cada contexto para a lista das pastas dos seus módulos (`backend/estoque` → `erp/stock` e `erp/stock-api`; `backend/acesso` → `platform/access` e `platform/access-api`; `backend/fundacao` → `platform/kernel`, `platform/persistence`, `platform/web` e `erp/app`). O pacote do JaCoCo vira caminho por `main_roots()`.

- [ ] **Passo 1:** escrever `test_modules.py`: `settings` sem include, com includes, e um módulo listado sem pasta (que reprova).
- [ ] **Passo 2:** implementar. Trocar os caminhos fixos dos scripts listados. `catalog.py` e `test_code_rules.py` passam a ler `build_files()` e `lockfiles()`. `acceptance.py` passa a usar `junit_reports()`.
- [ ] **Passo 3:** adicionar um caso de entrada vazia ao teste de cada script (`test_coverage.py` e os outros). O script reprova, nunca passa com zero.
- [ ] **Passo 4:** `upgrade.ps1` junta numa pasta temporária o `db/` e o `seed/` da revisão antiga, de onde estiverem (`src/main/resources` ou `*/*/src/main/resources`), e passa essa pasta como `ERP_MIGRATIONS_ROOT` (`Migrations` aceita uma raiz só). Testar contra `origin/master`.
- [ ] **Passo 5:** `-Stage Fast` e `-Stage Integration` verdes.
- [ ] **Passo 6:** commit `Scripts do harness leem todos os módulos e reprovam entrada vazia`.

### Tarefa 1.4: Dividir os testes unitários que vão cruzar módulos

**Arquivos (dividir sem mudar nenhum nome de método):**

| Hoje | Contextos | Para onde vai cada parte |
|---|---|---|
| `DomainRulesTest.kt` | 9 | o teste de regras de cada contexto (`AdministrationRulesTest`, `StockDomainTest`, `ProductionRulesTest`, `CostRulesTest`, `OutsourcingRulesTest`) ou novos `PurchasingRulesTest`, `PlanningRulesTest`, `DashboardRulesTest` |
| `CommercialRulesTest.kt` | costs + sales | `CostRulesTest` e um novo `SalesRulesTest` |
| `FoundationRulesTest.kt` | engineering + outsourcing | `EngineeringRulesTest` e `OutsourcingRulesTest` |
| `PlanningAndGrantRulesTest.kt` | access + planning | `PlanningRulesTest` e `PermissionRulesTest` |
| `KernelValuesTest.kt` | kernel + access | o caso que usa `access.domain` vai para `AuthorityTest` |
| `KernelInputsTest.kt` | kernel + web | os casos com `shared.web` vão para `WebErrorsTest` ou para um novo `ValueJsonTest` |

Um teste que importa só a `api` de outro contexto fica no consumidor e não precisa ser dividido.

- [ ] **Passo 1:** antes de dividir, salvar a lista de métodos de teste unitário aprovados (`Classe#método` dos XML de `-PtestSuite=unit`).
- [ ] **Passo 2:** dividir. Cada arquivo novo importa só o próprio contexto, as `api` de outros e a plataforma.
- [ ] **Passo 3:** a lista de **métodos** (só o nome, sem a classe) é idêntica à do Passo 1.
- [ ] **Passo 4:** `-Stage Fast` verde.
- [ ] **Passo 5:** commit `Testes unitários divididos pelo contexto que testam`.

### Tarefa 1.5: Simular o Pitest por módulo e cobrir as lacunas

**Arquivos:**
- Modificar: `build.gradle.kts`: `pitest { targetClasses` lê `-PpitTargets` e `targetTests` lê `-PpitTests` (padrão: os valores de hoje) `}`.
- Testes novos nos arquivos de regras de cada contexto.

- [ ] **Passo 1:** para cada futuro módulo com `domain` (kernel, access e os 9 contextos), rodar sozinho `./gradlew pitest -PmutationThreshold=0 -PpitTargets=erp.<ctx>.domain.* -PpitTests=<classes que vão morar no módulo>`. Anotar a nota em `linha-de-base.md`.
- [ ] **Passo 2:** para cada módulo abaixo de 90%, ou abaixo da nota do pacote na Tarefa 0.7, escrever testes `@Tag("unit")` no módulo dele até chegar lá.
- [ ] **Passo 3:** commit `Mutação medida por módulo futuro, com o piso de 90% em cada um`.

### Tarefa 1.6: Inventário de testes

**Arquivos:**
- Criar: `scripts/inventory.py`, `scripts/test_inventory.py`
- Criar (gerado): `docs/qa/modularizacao/testes.txt`, com uma linha `<suíte>|<Classe>#<método>` por teste aprovado (JUnit de todas as suítes, Playwright do E2E e de Operações).
- Modificar: `scripts/verify.ps1`: no estágio All, `python scripts/inventory.py --check` roda depois de `behavior_map.py`.

**Interfaces:**
- Produz: `inventory.py`. `--write` grava o arquivo. `--check` reprova se faltar algum teste do arquivo, se algum aparecer como `skipped` ou se a execução não tiver nenhum XML. Teste novo não reprova, mas é listado na saída.

- [ ] **Passo 1:** escrever `test_inventory.py`, com os casos: falta um teste, um teste `skipped`, zero XML, e teste novo (que passa e é listado).
- [ ] **Passo 2:** implementar.
- [ ] **Passo 3:** rodar os quatro estágios, um de cada vez, e depois `--write`. Revisar o total: tem de bater com a soma dos relatórios.
- [ ] **Passo 4:** commit `Inventário dos testes aprovados antes da divisão em módulos`.

---

## Fase 2 — Dividir em módulos (só mover)

Cada tarefa termina com `-Stage Fast` verde e um commit. As Tarefas 2.2 a 2.9 seguem a mesma receita:

1. `git mv` do código e dos testes do contexto para a pasta do módulo, mantendo o caminho do pacote (`erp/stock/src/main/kotlin/erp/stock/...`).
2. `build.gradle.kts` do módulo com o plugin de convenção e as dependências da tabela.
3. `include` no `settings.gradle.kts` e dependência no `erp:app`.
4. `ModuleGraphTest` verde.
5. `./gradlew :<módulo>:pitest -PmutationThreshold=90` sozinho na máquina.
6. Commit `Módulo <nome>`.

### Tarefa 2.1: Esqueleto: `build-logic`, `erp:app` com tudo dentro e `ModuleGraphTest`

**Arquivos:**
- Criar: `build-logic/settings.gradle.kts`, `build-logic/build.gradle.kts` (`kotlin-dsl`)
- Criar: `build-logic/src/main/kotlin/erp.kotlin.gradle.kts`. Aplica Kotlin JVM e `java-library`, alvo 21, `options.release = 21`, ktlint 1.7.1, detekt (`detekt.yml` da raiz), JaCoCo 0.8.14, `dependencyLocking { lockAllConfigurations() }`, o filtro `-PtestSuite` (`unit`, `architecture`, `integration` excluindo `unit`, `architecture` e `portrait`, `portrait`, `all`), `systemProperty("erp.root", rootDir.path)`, `base.archivesName = "erp-" + project.name`, e Pitest 1.30.2 com `-PpitTargets`/`-PpitTests`/`-PmutationThreshold` e `"pitest"(project(":tools:mutation-filter"))` (ADR 0007). Um módulo sem teste da suíte pedida não pode reprovar o build: conferir `failOnNoDiscoveredTests` na doc do Gradle 9.1. Quem garante que os testes rodaram é o inventário (1.6).
- Mover: `src/mutationFilter/java` para `tools/mutation-filter/src/main/java` (`java-library` com `compileOnly(libs.pitest.entry)`).
- Criar: `build-logic/src/main/kotlin/erp.spring.gradle.kts` (`erp.kotlin` + `plugin.spring` + o BOM do Spring Boot).
- Criar: `build-logic/src/main/kotlin/erp.app.gradle.kts`. É `erp.spring` + `application`, com `mainClass = erp.ApplicationKt`, `applicationName = "erp-industrial"` e o jar `erp-industrial`.
- Modificar: `gradle/libs.versions.toml`: versões dos plugins (a regra `kotlin:S6624` proíbe versão fora do catálogo).
- Modificar: `settings.gradle.kts` (`includeBuild("build-logic")`, `include(":erp:app")`) e `build.gradle.kts` da raiz (vazio, sem plugins).
- Mover: `src/main` e `src/test` para `erp/app/src/`, e `gradle.lockfile` para `erp/app/gradle.lockfile`, regerado com `--write-locks`.
- Criar: `erp/app/build.gradle.kts`
- Criar: `erp/app/src/test/kotlin/erp/harness/ModuleGraphTest.kt`
- Modificar: `compose.yaml:38`, que passa a montar `./erp/app/build/install/erp-industrial:/app:ro`.

**Interfaces:**
- Produz: `ModuleGraphTest` (`@Tag("architecture")`). Lê os `project(":…")` de cada `build.gradle.kts` (via `RepoFiles.modules()`) e os `import erp.*` de cada módulo, e confere as regras D1 a D6. Em D5, o conjunto de contextos importados pelo módulo é igual ao de dependências declaradas (`platform:*` conta pelo pacote). `tools/` fica fora de D2 a D6: não é código do produto.
- Produz: o arquivo de módulo de cada tarefa seguinte tem a forma `plugins { id("erp.spring") }` (ou `erp.kotlin` em `-api` e kernel) mais `dependencies { api(project(":…")) / implementation(project(":…")) }`. Um `-api` usa `api(...)` para o que aparece nas assinaturas dele.

- [ ] **Passo 1:** escrever `ModuleGraphTest`, com os casos negativos no `HarnessSelfTest`: um `build.gradle.kts` temporário de `platform:x` que depende de `erp:stock` (reprova D1) e um de `erp:sales` que depende de `erp:costs` (reprova D2).
- [ ] **Passo 2:** criar o `build-logic` e mover tudo para `erp/app`. Por enquanto só há um módulo, e as regras de vários módulos não têm o que conferir, mas D6 confere que `erp:app` tem código.
- [ ] **Passo 3:** a varredura de `RepoFiles.kotlinMain()` acha o mesmo número de arquivos de antes (`find src/main -name '*.kt' | wc -l` no commit da base).
- [ ] **Passo 4:** `-Stage Fast` e `-Stage Integration` verdes; o retrato do sistema e o retrato HTTP não mudaram.
- [ ] **Passo 5:** commit `Esqueleto multimódulo: build-logic e erp:app com o código inteiro`.

### Tarefa 2.2: `platform:kernel`

Mover `erp/shared/kernel` com `KernelInputsTest` e `KernelValuesTest`. Plugin `erp.kotlin`, sem dependências. O módulo não compila se alguém importar Spring nele: essa é a prova.

### Tarefa 2.3: `platform:persistence` e o registro de módulos do esquema

**Arquivos:**
- Mover: `erp/shared/adapters/persistence/*`, `db/callback/` e `MigrationsTest`.
- Modificar: `Migrations.kt:17-64`. `enum class SchemaModule` vira `data class SchemaModule(val key: String, val location: String, val order: Int, val baseline: Boolean)`, com as mesmas regras de hoje: `history = "flyway_history_$key"`, `baselineOnMigrate(true).baselineVersion("0")` quando `baseline` é verdadeiro, e as pastas `root + location` e `root + CALLBACK`. `Migrations` recebe `List<SchemaModule>` por injeção e ordena por `order`. Sai o filtro de `DEMO`.
- Criar: `platform/access/.../adapters/persistence/PlatformSchema.kt` (`@Bean SchemaModule("platform", "db/platform", 10, baseline = false)`) e `erp/app/src/main/kotlin/erp/ErpSchema.kt`. Este último tem `SchemaModule("erp", "db/erp", 20, true)` e, só com `ERP_DEMO=true` (padrão `false`, como hoje), `SchemaModule("demo", "seed/demo", 30, true)`.
- Modificar: `docs/adr/0011-migracoes-por-modulo.md`, no parágrafo "A forma no código".

- [ ] **Passo 1:** ajustar `MigrationsTest`. A ordem de três módulos registrados fora de ordem sai `platform`, `erp`, `demo`, e duas chaves iguais reprovam.
- [ ] **Passo 2:** implementar e ver o `MigrationsTest` passar.
- [ ] **Passo 3:** as linhas `flyway|...` do retrato do sistema ficam idênticas (mudam só as linhas `class|` e `bean|`, revisadas no diff). `CutoverTest`, `RecentUpgradeTest` e `upgrade.ps1` verdes.
- [ ] **Passo 4:** commit `Plataforma não conhece os módulos de esquema do ERP; cada um registra o seu`.

### Tarefa 2.4: `platform:web`

`erp/shared/web` com `WebErrorsTest`, `ReadinessTest` e `ValueJsonTest`.

### Tarefa 2.5: `platform:access-api` e `platform:access`

`erp/access/api` vai para `access-api`. O resto de `erp/access` vai para `access`, junto com `db/platform/` e os testes unitários do acesso (`AdministrationRulesTest`, `AuthorityTest`, `DirectoryIdentityTest`, `PermissionRulesTest`, `TenantLoginsTest`, `UnitProjectionGuardTest`). D1 passa a valer de verdade aqui.

### Tarefas 2.6 a 2.9: contextos industriais, na ordem das dependências

- **2.6** `engineering-api` e `engineering` (`EngineeringRulesTest`, `SheetTest`, `PhotoContentTest`, `PublishedBodyTest`)
- **2.7** `stock-api` e `stock` (`StockDomainTest`); `production-api` e `production` (`ProductionRulesTest`, `RoutingRulesTest`, `StageProjectionTest`); `purchasing-api` e `purchasing` (`PurchasingRulesTest`)
- **2.8** `planning-api` e `planning` (`PlanningRulesTest`); `outsourcing-api` e `outsourcing` (`OutsourcingRulesTest`); `costs-api` e `costs` (`CostRulesTest`, `StageRatesTest`)
- **2.9** `sales-api` e `sales` (`SalesRulesTest`); `dashboard` (`DashboardRulesTest`, `FactoryChangesLimitTest`, `QueryLimitsTest`)

Um commit por contexto, cada um com a receita do começo da fase.

### Tarefa 2.10: `erp:app` final

Ficam no `erp:app`:
- `Application.kt` e `application.properties`;
- `db/erp/` e `seed/demo/`;
- os testes de arquitetura (`BoundariesTest`, `TableOwnershipTest`, `PermissionKeysTest`, `MigrationLayoutTest`, `DomainJsonContractTest`, `ModuleGraphTest`, `HarnessSelfTest`);
- `CutoverTest`, todos os testes `@SpringBootTest`, os retratos e os auxiliares (`TestTenants`, `LedgerRewrite`, `WorkbookReference`, `FactDiscipline`);
- `src/test/resources`.

O `erp:app` tem só `implementation` dos módulos de implementação e o `testImplementation` que os testes de integração importam (D4, D5).

- [ ] **Passo 1:** conferir que não sobrou nada em `src/` na raiz: `test ! -e src`.
- [ ] **Passo 2:** `installDist`. Conferir que existem `erp/app/build/install/erp-industrial/bin/erp-industrial` e `lib/erp-industrial.jar`, e que os jars dos módulos se chamam `erp-<nome>.jar`, sem colidir com nenhum jar de terceiros.
- [ ] **Passo 3:** commit `erp:app junta os módulos e guarda os testes de integração`.

### Tarefa 2.11: Cobertura, Pitest, Sonar e CI

**Arquivos:**
- Modificar: `build-logic/.../erp.app.gradle.kts`. Relatório JaCoCo agregado de todos os módulos (confirmar o plugin de agregação na doc do Gradle 9.1), escrito em `erp/app/build/reports/jacoco/aggregate/jacocoTestReport.xml`. Mantém a leitura de `reports/unit.exec` e `reports/architecture.exec` da suíte de integração.
- Modificar: `scripts/coverage.py`, que passa a ler o relatório agregado.
- Modificar: `sonar-project.properties`: `sonar.sources=platform,erp,frontend/src,scripts,infra,.github/workflows`, `sonar.tests` com `**/src/test/**` por inclusão, o novo caminho do XML do JaCoCo e as exclusões ajustadas.
- Modificar: `.github/workflows/verify.yml`. Os caminhos `build/jacoco/test.exec`, `build/test-results/test/*.xml`, `build/distributions/*.tar`, `build/install`, `build/reports/jacoco/` e `check_test_results.py` passam para os globs `**/build/...` e para `erp/app/build/...`.
- Modificar: `.github/workflows/mutation.yml`: `./gradlew pitest -PmutationThreshold=90` em todos os módulos com `domain`, e o artefato `**/build/reports/pitest`.
- Modificar: `scripts/common.ps1` e `scripts/verify.ps1`, onde houver caminho de `build/`.

- [ ] **Passo 1:** `./scripts/verify.ps1` (All). `coverage.py` mostra cada contexto com pelo menos 90% de linhas e branches e nunca abaixo da base (0.7).
- [ ] **Passo 2:** push da branch sem abrir PR. O CI fica verde em todos os jobs, e os artefatos `api`, `*-evidence` e `coverage` não vêm vazios.
- [ ] **Passo 3:** commit `Cobertura agregada, Pitest por módulo, Sonar e CI nos caminhos novos`.

### Tarefa 2.12: Deploy com vários jars

**Arquivos:**
- Modificar: `scripts/test_deploy_release.py`, `scripts/test_upload_release.py`, com casos de `api/lib` com `erp-industrial.jar` e mais `erp-*.jar`.
- Modificar, se o teste pedir: `scripts/deploy_release.py`, `scripts/upload_release.py`.

- [ ] **Passo 1:** escrever o caso "release com jars de módulo". O pacote é aceito, todos os jars chegam ao destino e a reversão restaura o `lib/` anterior **inteiro**, sem sobrar jar de módulo.
- [ ] **Passo 2:** ajustar os scripts se o caso reprovar, e ver passar.
- [ ] **Passo 3:** commit `Deploy aceita e reverte release com jars de módulo`.

### Tarefa 2.13: Front em pacotes por contexto

O front já é dividido por pasta, e o ESLint (`no-restricted-imports`) impede importar o interior de outro contexto. A mudança troca essa regra de lint por uma garantia da resolução de módulos, como o compilador faz no back.

**Forma:** workspaces do npm em `frontend/packages/`:
- um pacote por contexto (`@erp/access`, `@erp/stock`…);
- mais `@erp/shared` e `@erp/app`, com o shell (`main.tsx`, menu e páginas).

O `package.json` de cada contexto expõe só `"exports": { ".": "./src/index.ts" }`. Um import do interior de outro contexto deixa de resolver, sem depender do lint. As dependências entre contextos ficam declaradas no `package.json` e são as medidas hoje:
- `dashboard`, `outsourcing` e `planning` dependem de `production`;
- `production` e `sales` dependem de `costs`;
- `stock` depende de `engineering`;
- todos dependem de `shared`.

- [ ] **Passo 1:** escrever `frontend/tests/package-graph.test.ts`, que confere D1 a D5 no front: um contexto não depende de `app`; dependência declarada é igual à importada; só `app` depende de todos. Os casos negativos usam um `package.json` temporário.
- [ ] **Passo 2:** mover um contexto por commit, na ordem das dependências: `shared`, `engineering`, `costs`, `production`, os demais, e `app` por último. Ajustar `tsconfig` (referências de projeto), Vite, Vitest (`projects`), Stryker (`mutate` por pacote, piso de 90%), ESLint, Prettier e o `api:types`, que passa a gravar em `packages/shared/src/api/schema.d.ts`.
- [ ] **Passo 3:** o build gera o mesmo `dist/`: a lista de arquivos pode mudar de hash, mas os chunks e as rotas são os mesmos. O retrato das telas (0.4) fica idêntico e a mutação por pacote não cai.
- [ ] **Passo 4:** ajustar `coverage.py` (as pastas `frontend/...` do `MODULES`), `behavior_map.py` e `inventory.py` (caminhos dos relatórios do Vitest), Sonar, `verify.yml`, a pasta `frontend/dist` montada pelo Compose e as regras de `AGENTS.md` (front: arquivo até 200 linhas; outro contexto só pelo pacote).
- [ ] **Passo 5:** `-Stage Fast` e `-Stage E2E` verdes (E2E no painel de Terminal). Um commit por pacote movido, e por último `Front em pacotes por contexto`.

## Fase 3 — Prova de equivalência (antes de abrir o PR)

### Tarefa 3.1: Bateria de equivalência

**Arquivos:**
- Criar: `docs/qa/modularizacao-AAAA-MM-DD.md`, com comando, resultado e evidência de cada passo.
- Criar: `scripts/compare_install.py`, `scripts/test_compare_install.py`.

**Interfaces:**
- Produz: `compare_install.py --base <jar-entries.txt> --base-libs <lib-jars.txt> <pasta install>`. Reprova se a união das entradas dos jars `erp-*.jar` e `erp-industrial.jar` (sem `META-INF/MANIFEST.MF`) for diferente das entradas do jar único da base, se uma entrada estiver em dois jars, ou se a lista de jars de terceiros mudar.

Todos os passos precisam passar. Qualquer diferença para tudo e vai para o usuário com a explicação antes de seguir.

- [ ] **E1. Inventário de testes:** depois dos quatro estágios, `python scripts/inventory.py --check` sem falta e sem `skipped`.
- [ ] **E2. Retrato do sistema** idêntico ao da base. Diferenças só nas linhas `class|` e `bean|` da Tarefa 2.3, já revisadas.
- [ ] **E3. Retrato HTTP** idêntico, byte a byte.
- [ ] **E4. Retrato das telas** idêntico.
- [ ] **E5. Mapa de comportamento:** `python scripts/behavior_map.py` com 0 lacunas e todas as provas aprovadas nesta execução.
- [ ] **E6. Mutação:** `./gradlew pitest -PmutationThreshold=90` sozinho na máquina. Cada módulo fica com pelo menos 90% e nunca abaixo da nota da Tarefa 1.5. No front, o Stryker por pacote fica com pelo menos 90% e nunca abaixo de `stryker-por-contexto.csv` (0.7).
- [ ] **E7. Cobertura:** `coverage.py` com cada contexto em pelo menos 90% de linhas e branches e nunca abaixo da base.
- [ ] **E8. Banco:** esquema do zero igual ao `schema.sql` da base (`database_compare.py diff`), e upgrade a partir de `origin/master` verde (M9).
- [ ] **E9. Artefato:** `compare_install.py` verde. A pilha local sobe pelo `bin/erp-industrial`, e `/api/ready` responde 200.
- [ ] **E10. Partida e memória:** a mediana de três partidas e a memória do contêiner ficam no máximo 10% acima da base. Se passar, parar e decidir com o usuário.
- [ ] **E11. Sonar:** `ncloc` de Kotlin e de TypeScript (a configuração do build do front pode somar poucas linhas, revisadas uma a uma) e número de arquivos analisados iguais aos da base, e nenhuma issue nova.
- [ ] **E12. Ensaio manual curto:** no navegador do app, para cada perfil, abrir cada tela de `docs/comportamento/*.md` na pilha local com a demonstração e executar uma ação de escrita por contexto. Registrar no relatório de QA.
- [ ] **Passo final:** commit `QA da modularização: equivalência comprovada`.

---

## Fase 4 — Instruções, documentação, grafo e memória (no mesmo PR)

### Tarefa 4.1: ADR e instruções

**Arquivos:**
- Criar: `docs/adr/0012-modulos-por-contexto.md`. Registra o layout, as regras D1 a D6, por que existe o `-api` separado, por que `domain` não tem módulo próprio, as migrações continuarem no módulo dono (`platform:access` e `erp:app`) e como criar um contexto novo. Atualizar `docs/adr/README.md`.
- Modificar: `AGENTS.md`:
  - os caminhos (`<módulo>/src/main/kotlin`);
  - o item 1 do padrão 10/10 (o compilador e o `ModuleGraphTest` guardam as fronteiras);
  - a lista de testes do harness (`ModuleGraphTest`, `HarnessSelfTest`, `RepoFiles`, retratos, `behavior_map.py`, `inventory.py`);
  - uma regra nova: **toda feature atualiza `docs/comportamento/` e os retratos no mesmo PR**;
  - como rodar um módulo (`./gradlew :erp:stock:test`);
  - no front: um pacote por contexto em `frontend/packages/`, outro contexto só pelo `index.ts` do pacote dele, e o `package-graph.test.ts` no lugar da regra `no-restricted-imports` do ESLint (retirar a regra, que fica redundante).
- Modificar: `docs/como-criar-feature.md`. Cada passo diz em qual módulo (e em qual pacote do front) o arquivo nasce, e há uma seção nova, "Contexto novo": criar `-api` e o módulo de implementação, o `include`, a dependência no `erp:app`, o pacote `@erp/<contexto>` com a dependência no `@erp/app`, o `TableOwnershipTest`, o mapa e o `coverage.py`.
- Modificar: `.github/pull_request_template.md`, com os itens novos:
  - "Mapa de comportamento atualizado";
  - "Retratos regenerados e diferença revisada";
  - "Dependência entre módulos só pelo `-api`";
  - e o caminho novo do `TableOwnershipTest` e do `PortContractTest`.
- Modificar: `docs/README.md` (índice: este plano, `docs/comportamento/`, ADR 0012), `docs/glossario.md` ("módulo", "contrato `-api`", "retrato", "mapa de comportamento"), `docs/versoes.md` (`kotlin-dsl` e plugins do `build-logic`), `docs/deploy.md` (caminho do `installDist` e jars em `lib/`) e `docs/adr/0007-piso-de-mutacao.md` (Pitest por módulo).
- Corrigir os caminhos `src/main`/`src/test` nos documentos que os citam: `docs/plano-arquitetura-alvo.md`, `docs/plano-*.md`, `docs/conferencia-planilha-*.md`, `docs/validacao-planilha-fabrica.md`.

- [ ] **Passo 1:** escrever.
- [ ] **Passo 2:** `grep -rn 'src/main/kotlin/erp\|src/test/kotlin/erp\|frontend/src/' AGENTS.md docs .github` sai vazio, exceto em registros históricos de QA e em `docs/comportamento/telas-producao.md`.
- [ ] **Passo 3:** commit `ADR 0012, AGENTS.md, receita, template de PR e documentação nos módulos`.

### Tarefa 4.2: Grafo do projeto

- [ ] **Passo 1:** rodar `/graphify . --update` completo, porque a mudança em docs é grande, e conferir que as comunidades do `GRAPH_REPORT.md` seguem os módulos.
- [ ] **Passo 2:** commit `Grafo do projeto depois da modularização`, com o `graphify-out/` inteiro.

### Tarefa 4.3: Memória e plano do Financeiro

- [ ] **Passo 1:** reescrever a memória `modularizacao-decisoes` (já existe) como estado entregue: D1 a D6, `-api`, front em pacotes, PR único, onde estão os retratos e o mapa, e o SHA da base. Atualizar o `MEMORY.md`.
- [ ] **Passo 2:** atualizar `corte-migracoes-plano` (corte entregue), `estranhezas-decisoes` (correções entregues) e `roteiro-10-de-10-e-auditoria` (estado atual), e apagar o que não vale mais.
- [ ] **Passo 3:** marcar o R1 como feito em `Lufan Financeiro/docs/erp/03-opcao-c-refatoracoes-no-erp.md`, com o link do PR. A pasta não tem git.

### Tarefa 4.4: Abrir o PR

- [ ] **Passo 1:** `./scripts/verify.ps1 -Base <SHA da base>` completo, um estágio de cada vez, com E2E e Operations no painel de Terminal.
- [ ] **Passo 2:** abrir o PR com auto merge. A descrição traz, em seções separadas, as correções da Fase C (uma linha por item, com o link de `estranhezas.md` e do relatório `correcoes-mapa`), porque elas mudam comportamento, e a modularização, com o resumo da Fase 3 e o link do relatório de QA.
- [ ] **Passo 3:** depois do merge, conferir o gate do Sonar no master.

## Fase 5 — Deploy e conferência em produção

- [ ] Deploy pelo caminho normal, com aprovação manual do ambiente `production`. `flyway_history_platform` e `flyway_history_erp` ganham só as linhas das migrações criadas na Fase C, se houver (conferir).
- [ ] Depois do deploy, para cada cliente: `/api/ready` responde 200, o login funciona, cada tela do menu abre com o perfil administrador e uma consulta de cada contexto devolve dados. Conferir, só olhando, que a tela de concessões operacionais (C1) sumiu e que as chaves removidas não aparecem em Permissões. Nada é gravado em produção para testar. Se algo falhar, reverter para o release anterior pelo `deploy_release.py` (a reversão de migração da Fase C, se houver, segue o ADR 0011).
- [ ] Registrar em `docs/qa/modularizacao-AAAA-MM-DD.md`.
