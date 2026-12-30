# 0049: a Fábrica sai do Acesso

Data: 30/12/2026. Situação: aceita. Acrescenta um contexto ao mapa do [ADR 0012](0012-modulos-por-contexto.md); as migrações seguem o [ADR 0011](0011-migracoes-por-modulo.md). Onde os ADR [0021](0021-produtividade-e-manutencao.md) e [0026](0026-inicio-e-fim-da-tarefa.md) dizem que o horário da equipe fica no Acesso, vale este.

## Contexto

O módulo de Acesso guardava duas coisas diferentes: quem pode fazer o quê, e como a fábrica está organizada. Setores, parâmetros dos setores e horário de trabalho das equipes, com os postos, não são permissão: a Engenharia os usa no roteiro, a Produção no tempo medido e a Produtividade nas horas. Eles moravam ali porque a tela de Permissões os cadastra. Quem só queria a lista de setores dependia do contrato da autorização.

A conta de autorização compara apenas o id do setor. O nome e a marca de etapa entram no resumo que a tela mostra, não na decisão.

## Decisão

- Dois módulos novos: `platform/plant-api`, com os dados e as portas (`PlantSectors`, `SectorNames`, `SectorRegistry`, `ScheduleRegistry`, `SectorHours`, `SectorShifts`), e `platform/plant`, com as regras e o SQL. A Fábrica não depende de nenhum contexto; o Acesso depende só da `plant-api`.
- A Fábrica é dona das tabelas `sector` e `team_schedule`. As migrações não mudam de lugar nem de conteúdo: as duas tabelas nasceram em `db/platform`, que passa a ter dois donos no `TableOwnershipTest`.
- A tela de Permissões continua uma só, com as mesmas rotas, no Acesso. O comando dele trava o grupo, exige o administrador, confere que nenhuma equipe ou regra usa o setor, chama a Fábrica, audita e publica. A gravação da Fábrica exige uma transação aberta (`Propagation.MANDATORY`), para valer ou se desfazer junto com o comando. A transação sozinha não prova a trava, o administrador, o uso nem a auditoria: por isso só o Acesso e a própria Fábrica dependem das portas que gravam, `SectorRegistry` e `ScheduleRegistry`, e `BoundariesTest.onlyTheAccessWritesTheFactory` reprova qualquer outro contexto. Os demais usam as portas de leitura.
- `SavedSector.changed` diz se houve gravação. A repetição do pedido não grava, então o Acesso não audita nem publica.
- Ficam no Acesso a equipe, com integrantes e direitos; o uso do setor, que se conta nas equipes e nas regras; o texto do horário na auditoria; e a unidade: as tabelas `plant` (com o fuso de `plant_calendar`, lido pelo `PlantDirectory`) e `plant_lock` (a linha que o `PlantLock` trava), que a própria autorização usa. `Workstation.kt` também fica: apesar do nome, ele não cadastra posto de trabalho; decide que ações a estação anuncia e que rotas a conta abre, e isso é autorização. Os postos da equipe são `TeamSchedule.stations`, da Fábrica. O dia de hoje chega à Fábrica por parâmetro, para ela não depender do Acesso.
- O teto de 128 do nome dos cadastros é um só, `Limits.RECORD_NAME`, no kernel.

## Consequências

- Nada muda para quem usa: rotas, JSON, mensagens, dados gravados e a quantidade de consultas de cada rota são os mesmos (`openapi.json` e `HttpPortraitTest`).
- Quem precisa de setor ou de horas depende da `plant-api`, sem ver a autorização. `ModuleGraphTest` e `BoundariesTest.contextsHaveNoCycles` reprovam a volta: a Fábrica nunca importa o Acesso.
- `TableOwnershipTest.onlyTheOwnerQueriesItsTables` reprova o SQL do Acesso que ler `sector` ou `team_schedule`. As chaves estrangeiras entre as tabelas da plataforma continuam.
- Um comando de setor passa por dois módulos. É o preço de manter uma tela, uma trava e uma trilha de auditoria.
- `SectorRulesTest` e `TeamScheduleTest` guardam as regras na Fábrica; `TeamRecordScheduleTest`, o horário na ficha da equipe; `UserAdministrationTest`, `TeamScheduleFlowTest` e `CommandRacesTest`, os comandos inteiros.

## Justificativa na documentação

- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): a dependência `implementation` não chega à compilação de quem consome a biblioteca. É por isso que quem usa o Acesso não enxerga a Fábrica sem declará-la.
- [Spring: propagação da transação](https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/tx-propagation.html): quem participa de uma transação aberta fica no escopo da de fora e, por padrão, segue o isolamento dela. A gravação da Fábrica vale ou se desfaz junto com o comando do Acesso.
- [Spring: Propagation](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/transaction/annotation/Propagation.html): `MANDATORY` usa a transação corrente e lança exceção se não houver nenhuma.
- [ArchUnit: ciclos entre fatias](https://www.archunit.org/userguide/html/000_Index.html): `slices().matching("..(*)..").should().beFreeOfCycles()` agrupa as classes pelo pacote e confere a dependência em círculo entre os grupos. É a regra que barra a volta da Fábrica para o Acesso.
