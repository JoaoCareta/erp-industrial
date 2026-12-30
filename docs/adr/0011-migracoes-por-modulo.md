# 0011: migrações por módulo, só para frente, com prova de equivalência

Data: 04/12/2026. Situação: aceita.

## Contexto

Até aqui o ERP tinha uma pasta só (`db/migration`, V1–V72) e um histórico só (`flyway_schema_history`), com a demonstração (`db/demo`) numerada na mesma sequência. As migrações carregavam correções de dados de um piloto, renomeações em vários passos e checksums reescritos à mão (`pilot-checksums.sql`). Ler o esquema exigia reaplicar 72 arquivos, e uma instalação nova repetia a história inteira. O plano da opção C (Financeiro ao lado do ERP) precisa que cada módulo tenha o seu histórico.

## Decisão

**O corte.** O esquema de produção vira três baselines por módulo, geradas do banco e conferidas contra ele: `V1` tabelas (mais os catálogos fixos da plataforma), `V2` visões, `V3` gatilhos. Os gatilhos ficam por último porque cinco deles recalculam numeração e grupo na inclusão. Produção não migra no lugar: um banco novo recebe as baselines até a V2, `scripts/cutover.py` copia os dados do banco antigo (catálogos substituídos pelos da origem, contadores `auto_increment` preservados, colunas geradas recalculadas) e só termina se contagem, SHA-256, contadores e FKs baterem tabela a tabela; depois a V3. `scripts/database_compare.py` prova que o esquema do banco antigo e o do novo são o mesmo. O passo a passo da janela está em [deploy.md](../deploy.md).

**A forma no código.** `SchemaModule(key, location, order, baseline)` é um bean registrado pelo módulo dono das migrações: o Acesso registra `platform` (`db/platform`, ordem 10, em `PlatformSchema`), e o `erp:app` registra `erp` (`db/erp`, ordem 20) e, só com `ERP_DEMO=true`, `demo` (`seed/demo`, ordem 30), em `ErpSchema`. A plataforma não conhece os módulos do ERP. `erp.shared.adapters.persistence.Migrations` recebe a lista registrada, recusa duas chaves iguais e deriva da configuração `spring.flyway.*` um Flyway por módulo, em ordem crescente, com o histórico `flyway_history_<key>`. O callback de collation (`db/callback/beforeEachMigrate.sql`, em `platform:persistence`) vale para todos. A plataforma (`baseline = false`) sobe sem `baselineOnMigrate`: diante de um banco com tabelas e sem o histórico dela, como o banco antigo, a API recusa subir. Os módulos seguintes encontram as tabelas da plataforma e começam o próprio histórico numa linha de base V0.

**As regras para as próximas migrações.**

- **M1. Dono e local.** Uma migração só cria ou altera tabelas do seu módulo: `access` e `plant` (a Fábrica, [ADR 0049](0049-a-fabrica-sai-do-acesso.md)) em `db/platform`, o resto em `db/erp`. Nenhuma FK vai da plataforma para o ERP. `TableOwnershipTest` confere.
- **M2. Numeração** sequencial por módulo, sem repetir e sem pular. Duas branches com o mesmo número: a segunda a entrar renumera. `MigrationLayoutTest` confere.
- **M3. Nome** `V<n>__<contexto>_<o_que_muda>.sql`, em inglês e snake_case (`V4__stock_add_reservation_reason.sql`).
- **M4. Imutável depois do merge.** Correção ou desfazer é uma migração nova, que cita no cabeçalho a que corrige.
- **M5. Só para frente e compatível** com a versão anterior da API ainda no ar: renomear, trocar tipo ou tornar obrigatório é expandir → preencher → passar a usar → remover num release seguinte. `drop` de coluna ou tabela com dado exige ADR.
- **M6. Esquema e dados separados.** Catálogo fixo entra na migração que cria a tabela ou numa migração própria. Correção de dado é migração própria e idempotente, com a contagem esperada no PR.
- **M7. Demonstração fora dos módulos**, em `seed/demo`, só com `ERP_DEMO=true` (`up.ps1`, `verify.ps1`). Os placeholders do emissor (`issuer`, `jwks`) ficam ali.
- **M8. Estilo da DDL:** `engine=InnoDB`, `utf8mb4_nopad_bin`, chave `(group_id | plant_id, id)`, dinheiro `decimal(18,2)` com check (ADR 0008), quantidade `decimal(18,6)`, `unique(plant_id, request_id)` para idempotência, nomes explícitos `fk_<tabela>_<coluna>`, `ix_<tabela>_<colunas>`, `ck_<tabela>_<regra>` (as baselines mantêm os nomes herdados).
- **M9. Provas no CI** (Integration, `upgrade.ps1`): instalação do zero; upgrade a partir de `origin/master`; esquema do zero idêntico ao do upgrade (`database_compare.py diff`). Enquanto `origin/master` tiver `db/migration`, o upgrade é o ensaio do corte inteiro.
- **M10. Nova consolidação só por ADR**, pelo mesmo roteiro: réplica local, corte, comparação, janela.

## Consequências

- Uma instalação nova aplica 6 arquivos em vez de 72; o esquema de cada módulo se lê em `V1`–`V3`.
- O corte é a única exceção a M5: o banco antigo fica intacto e é o caminho de volta.
- O Flyway antigo recusa o banco novo (não tem `flyway_schema_history`) e a API nova recusa o antigo: nenhuma das duas versões sobe no banco errado.
- `scripts/migrate_database.py` (PostgreSQL → MariaDB) e o SQL de checksums do piloto saem do repositório; a migração de 26/11 está registrada em [migracao-mariadb.md](../migracao-mariadb.md).

## Justificativa na documentação

- [Flyway: perguntas frequentes](https://documentation.red-gate.com/flyway/reference/usage/frequently-asked-questions): para partes com ciclo de vida próprio, a página manda usar várias instâncias do Flyway, cada uma com o próprio histórico e a própria pasta. Ela separa por esquema do banco; aqui o esquema é um só, e a separação é pela tabela de histórico.
- [Flyway: table](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-table-setting): o nome da tabela de histórico é configurável, o que permite um `flyway_history_<key>` por módulo no mesmo esquema.
- [Flyway: baselineOnMigrate](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-baseline-on-migrate-setting): sobre um esquema com tabelas e sem histórico, o `migrate` marca uma linha de base e aplica só o que vem acima dela. Os módulos seguintes usam isso com a V0; a plataforma não usa, para recusar um banco desconhecido.
- [Flyway: validate](https://documentation.red-gate.com/flyway/reference/commands/validate): compara o checksum da migração aplicada com o do arquivo e acusa a diferença, o que sustenta a M4 (imutável depois do merge).
- [MariaDB: commit implícito](https://mariadb.com/docs/server/reference/sql-statements/transactions/sql-statements-that-cause-an-implicit-commit): comando de esquema confirma a transação e não pode ser desfeito por rollback. É um motivo da M5: a correção vai para frente, e o esquema novo precisa servir à versão anterior.
