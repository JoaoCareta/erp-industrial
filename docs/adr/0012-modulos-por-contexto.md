# 0012: um módulo do Gradle e um pacote do npm por contexto

Data: 05/12/2026. Situação: aceita; revista pelo [0025](0025-fato-sem-consumidor-fica-na-aplicacao.md) quanto aos fatos: o fato que nenhum outro contexto consome fica na `application`.

## Contexto

Até aqui o backend era um projeto só (`src/main/kotlin/erp/<contexto>`), e o front, uma pasta só (`frontend/src/<contexto>`). As fronteiras entre contextos dependiam de testes de arquitetura (`BoundariesTest`) e de uma regra do ESLint (`no-restricted-imports`). O compilador deixava qualquer arquivo importar qualquer outro, e o erro só aparecia depois, no teste. O plano da opção C (Financeiro ao lado do ERP) precisa de contextos que se possam separar e versionar sem ler o resto do código. A mudança foi feita sem mudar o comportamento: a prova de equivalência está em [modularizacao-2026-12-05.md](../qa/modularizacao-2026-12-05.md).

## Decisão

**Layout.** Cada contexto do ERP tem dois módulos do Gradle: `erp/<contexto>-api` (pacote `erp.<contexto>.api`: contratos, fatos e portas) e `erp/<contexto>` (`domain`, `application` e `adapters`). O Painel e Vendas não têm `-api`, porque nenhum outro contexto os chama. O acesso fica em `platform/access-api` e `platform/access`, ao lado da base comum: `platform/kernel` (`erp.shared.kernel`), `platform/persistence` (`erp.shared.adapters.persistence`) e `platform/web` (`erp.shared.web`). O `erp/app` tem só o `Application`, a configuração, as migrações do ERP, a demonstração e os testes de integração. Os plugins de convenção `erp.kotlin`, `erp.spring` e `erp.app` ficam em `build-logic/`. O `tools/mutation-filter` é ferramenta, não produto.

No front, cada contexto é um pacote do npm em `frontend/packages/<contexto>` (`@erp/<contexto>`), com `@erp/shared` (API, comandos, formatos e componentes comuns) e o shell `@erp/app` (login, menu e páginas).

**Regras de dependência**, conferidas pelo `ModuleGraphTest` no back e pelo `frontend/tests/package-graph.test.ts` no front:

- **D1.** Nenhum módulo `platform:*` depende de `erp:*`. No front, o `shared` não depende de contexto.
- **D2.** Um módulo de implementação chega a outro contexto só pelo `-api` dele. No front, outro contexto só pelo `index.ts` do pacote dele.
- **D3.** Um `-api` depende só do kernel e de outros `-api`, e não tem Spring.
- **D4.** Só o `erp:app` depende de módulos de implementação. No front, só o `app` depende de todos, e nenhum contexto depende dele.
- **D5.** A dependência declarada (`build.gradle.kts`, `package.json` e `tsconfig.json`) é exatamente a que os `import` usam: nem sobra, nem falta.
- **D6.** Cada módulo tem código, e só dos pacotes que lhe cabem.

**Por que o `-api` é um módulo separado.** Com o contrato e a implementação no mesmo módulo, quem depende do contrato enxergaria também o `domain` e os adaptadores do outro contexto. Separados, o compilador recusa o `import` errado, e o `-api` fica pequeno, sem Spring e fácil de versionar. A SPI continua na `api` de quem consome ([ADR 0002](0002-spi-na-api-do-consumidor.md)).

**Por que o `domain` não tem módulo próprio.** Ele não é reaproveitado fora do contexto, e um módulo a mais por contexto dobraria o número de projetos sem ganhar fronteira nova. A regra "o `domain` não conhece Spring, JDBC nem Jackson" continua no `BoundariesTest.layersPointInward`.

**Migrações no módulo dono.** As regras do [ADR 0011](0011-migracoes-por-modulo.md) não mudam. `db/platform` fica em `platform/access`, registrado pelo `PlatformSchema`, e `db/erp` e `seed/demo` ficam em `erp/app`, registrados pelo `ErpSchema`. `db/erp` não foi dividido por contexto. O callback de collation fica em `platform/persistence`.

**Contexto novo.** O passo a passo está em [como-criar-feature.md](../como-criar-feature.md#contexto-novo):

1. criar `erp/<contexto>-api` e `erp/<contexto>`, com o `include` no `settings.gradle.kts` e a dependência no `erp/app`;
2. criar o pacote `@erp/<contexto>` e declará-lo no `@erp/app`;
3. registrar as tabelas no `TableOwnershipTest`, as telas no mapa de `docs/comportamento/` e o contexto no `coverage.py`.

## Consequências

- O compilador barra a dependência errada antes de qualquer teste. Os testes do harness conferem que a declaração e o uso batem (`ModuleGraphTest`, `package-graph.test.ts`) e que o próprio harness reprova os casos errados (`HarnessSelfTest`).
- Cada módulo roda sozinho (`./gradlew :erp:stock:test`), e o Pitest mede a nota por módulo ([ADR 0007](0007-piso-de-mutacao.md)).
- O pacote final é o mesmo conjunto de classes, repartido em jars em `lib/` (`installDist`, `bin/erp-industrial`). O `scripts/compare_install.py` prova a equivalência com o jar único antigo.
- No Sonar, cada módulo vira um módulo de análise. Caminho de relatório é relativo à pasta do módulo, por isso o `verify.yml` passa o caminho absoluto do JaCoCo. A análise do Kotlin também passa a ser feita módulo a módulo.
- Uma mudança de comportamento precisa atualizar `docs/comportamento/` e os retratos (sistema, HTTP e telas) no mesmo PR. O `behavior_map.py` e o `inventory.py` reprovam lacunas.
- Mais arquivos de build. Os plugins de convenção mantêm cada `build.gradle.kts` com poucas linhas.

## Justificativa na documentação

- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): a dependência `implementation` não vaza para a compilação de quem consome, e o uso acidental de um tipo interno falha ao compilar. É o que faz do `-api` a única porta de um contexto.
- [Gradle: plugins de convenção](https://docs.gradle.org/9.1.0/userguide/implementing_gradle_plugins_precompiled.html): servem para impor o padrão do projeto e simplificar o build, e é o que mantém curto cada `build.gradle.kts`.
- [npm: workspaces](https://docs.npmjs.com/cli/v11/using-npm/workspaces): gerencia vários pacotes locais dentro de um pacote raiz, que é a forma de `frontend/packages`.
- [Node: exports](https://nodejs.org/docs/latest-v24.x/api/packages.html): só o que está em `exports` pode ser importado do pacote. Cada pacote expõe só o `index.ts`.
- [TypeScript: project references](https://www.typescriptlang.org/docs/handbook/project-references.html): dividir o programa em projetos reforça a separação lógica entre as partes e melhora o tempo de compilação.
