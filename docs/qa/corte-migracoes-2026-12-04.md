# Corte das migrações: réplica, inventário e ensaios (04/12/2026)

Plano: `Lufan Financeiro/docs/erp/04-migracoes-corte-e-padrao.md` (revisão 2); decisão: [ADR 0011](../adr/0011-migracoes-por-modulo.md); roteiro da janela: [deploy.md](../deploy.md). Só números e hashes; nenhum dado do cliente. Os retratos completos ficam em `.erp-local/replica/ensaio/` (fora do git).

## L1: fidelidade da réplica

- **Origem:** `mundoluf_bd01` em produção, MariaDB **11.8.10**, dump às 17:44 (`mariadb-dump --single-transaction --quick --hex-blob --triggers --routines --events`, conta de migração, `.cnf` temporário no servidor, senha sem sair de lá). Arquivo: `.erp-local/replica/producao-20261204-174437.sql.gz` (38 KB, ignorado pelo git).
- **Réplica:** contêiner `erp-replica-db` (`mariadb:11.8.10`, volume `erp-replica-data`, `127.0.0.1:55434`), com a configuração de produção: `utf8mb4_uca1400_ai_ci` como collation do servidor, o mesmo `sql_mode`, fuso `-03` e a conta `mundoluf_u01@localhost` (DEFINER) com os mesmos privilégios. Banco local: `producao`.
- **Restauração:** sem erro. O dump troca a collation do banco em volta de cada gatilho (`ALTER DATABASE \`mundoluf_bd01\``); na carga, só essas linhas trocam o nome do banco para `producao`.
- **Resultado:** 55 tabelas, 18 visões, 43 gatilhos, 0 rotinas, 0 eventos, 677 linhas. Contagem **e** `CHECKSUM TABLE … EXTENDED` iguais aos de produção em **todas as 55 tabelas** (produção consultada logo depois, com a API no ar; nenhuma escrita no intervalo).

| Tabela | Linhas | Checksum (réplica) | Produção |
|---|---:|---:|---|
| `access_audit` | 194 | 3743813704 | igual |
| `access_profile` | 4 | 1539736371 | igual |
| `access_profile_right` | 88 | 215237052 | igual |
| `access_team` | 6 | 1299876384 | igual |
| `access_team_member` | 21 | 1204418890 | igual |
| `access_team_right` | 56 | 1278984040 | igual |
| `account` | 17 | 4206890065 | igual |
| `assembly_component` | 0 | 0 | igual |
| `assembly_receipt` | 0 | 0 | igual |
| `assembly_separation` | 0 | 0 | igual |
| `assignment` | 5 | 3405228057 | igual |
| `business_group` | 1 | 3694151548 | igual |
| `catalog_lock` | 0 | 0 | igual |
| `cost_stage_rate` | 6 | 51586743 | igual |
| `draft` | 1 | 2754621532 | igual |
| `external_return` | 0 | 0 | igual |
| `external_shipment` | 1 | 486570055 | igual |
| `external_supplement` | 0 | 0 | igual |
| `finished_kit_receipt` | 0 | 0 | igual |
| `finished_stock` | 0 | 0 | igual |
| `flyway_schema_history` | 44 | 2910581335 | igual |
| `internal_consumption` | 0 | 0 | igual |
| `internal_order_cost` | 0 | 0 | igual |
| `internal_receipt` | 0 | 0 | igual |
| `item` | 45 | 2531176866 | igual |
| `item_photo` | 0 | 0 | igual |
| `job_role` | 6 | 4189057462 | igual |
| `kit_correction` | 0 | 0 | igual |
| `material_purchase` | 1 | 4075043288 | igual |
| `operational_action` | 22 | 1387658339 | igual |
| `operational_decision` | 0 | 0 | igual |
| `operational_grant` | 0 | 0 | igual |
| `person_rule` | 61 | 3247400420 | igual |
| `piece_account` | 0 | 0 | igual |
| `piece_movement` | 0 | 0 | igual |
| `plant` | 1 | 691891515 | igual |
| `plant_calendar` | 0 | 0 | igual |
| `production_order` | 2 | 4135840166 | igual |
| `production_stage_report` | 3 | 399409406 | igual |
| `product_base_price` | 1 | 3433973349 | igual |
| `product_channel_price` | 0 | 0 | igual |
| `product_sale` | 0 | 0 | igual |
| `publication` | 1 | 3068510772 | igual |
| `removed_record` | 1 | 1969949056 | igual |
| `role_action` | 16 | 2124246071 | igual |
| `sales_channel` | 4 | 1962886815 | igual |
| `sale_dispatch` | 0 | 0 | igual |
| `sale_return_event` | 0 | 0 | igual |
| `sector` | 6 | 666132726 | igual |
| `stock_account` | 17 | 1779129614 | igual |
| `stock_movement` | 24 | 2807104780 | igual |
| `stock_reservation` | 8 | 2371725410 | igual |
| `team_member` | 0 | 0 | igual |
| `tenant` | 1 | 3392492308 | igual |
| `user_policy` | 13 | 71539358 | igual |

## L2: inventário

| Item | Achado | Efeito no plano |
|---|---|---|
| Histórico do Flyway | 44 versões, todas com sucesso, exatamente as de `TARGET_CORE_VERSIONS` (V1…V72). V19 e V43 já com os checksums corrigidos | Nada a acertar antes do corte |
| Migrações de `db/demo` | **Nenhuma aplicada** (sem V3, V4, V8, V11, V14, V16, V46, V52, V54, V70) | Decisão 4 da seção 9 cai: não há demo em produção |
| Versão do MariaDB | Produção **11.8.10**; `compose.yaml` e CI usam **11.4.13** | Decidido em 04/12: o projeto (compose e CI) sobe para 11.8.10 neste PR |
| Configuração do servidor | `sql_mode` = `STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_AUTO_CREATE_USER,NO_ENGINE_SUBSTITUTION`; collation `utf8mb4_uca1400_ai_ci`; fuso `SYSTEM` (-03); `lower_case_table_names=0`; `row_format` dynamic | A réplica e o servidor simulado (L12) usam esses valores |
| Contadores `auto_increment` | `access_audit` **201 com máximo 198** (dois números consumidos sem linha); os outros cinco = máximo + 1 (`external_shipment` 2, `production_order` 3, `production_stage_report` 4, `removed_record` 2, `stock_movement` 25) | Confirma a regra 3.3.3: sem copiar o contador, a auditoria reutilizaria os ids 199 e 200 |
| DEFINER | 18 visões (`SQL SECURITY DEFINER`) e 43 gatilhos, todos de `mundoluf_u01@localhost` | Igual ao previsto (3.3.10) |
| Collation dos gatilhos | Os 43 foram criados com o banco em `utf8mb4_uca1400_ai_ci` (`database_collation`); o banco hoje está em `utf8mb4_nopad_bin`. Na baseline, nascem com `nopad_bin` (callback) | Diferença explicada: o comparador registra o `database_collation` dos gatilhos à parte; o corpo e a ordem continuam idênticos. Os gatilhos comparam colunas, cuja collation não muda |
| Collation de tabelas e colunas | Todas as tabelas de dados em `nopad_bin`. Fora disso, só as colunas JSON (`utf8mb4_bin`: `production_order.materials/pieces/stock_output`, `publication.body`, `draft.body`, `removed_record.snapshot`), `item.code_key` (`utf8mb4_unicode_ci`, de propósito) e o `flyway_schema_history` | Nada a acertar |
| Donos | As 72 tabelas e visões (fora o histórico) batem **exatamente** com o `TableOwnershipTest`: nenhuma sem dono, nenhuma com dono faltando | Divisão `platform`/`erp` confirmada |
| Rotinas e eventos | Nenhum | — |
| Padrão por relógio local | Só `flyway_schema_history.installed_on` | O fuso -03 do servidor não afeta dados |
| `api.env` | Tem `SPRING_FLYWAY_LOCATIONS=classpath:db/migration` | Sai no passo 6 da janela, como previsto |
| Cliente | 1 grupo (`mundo-eduk`), 1 unidade, 1 `tenant` ativo | — |

**Divergências sem explicação: nenhuma.**

## L3: as baselines reproduzem o esquema de produção

`database_compare.py snapshot schema` (tabelas e opções, colunas na ordem, índices, FKs com regras, checks, visões, gatilhos, rotinas e eventos) em três bancos da réplica: `producao`, `legado` (as 72 migrações de `origin/master` num banco vazio) e `baseline` (as 6 baselines novas). **0 diferença** entre os três: 54 tabelas, 405 colunas, 142 índices, 86 FKs, 66 checks, 18 visões, 43 gatilhos. Prova negativa: uma coluna a mais em `sector` e um gatilho a menos aparecem como diferença. A demonstração (`seed/demo`) sobre as baselines dá o mesmo esquema e os mesmos dados do legado com `db/demo`: 0 diferença.

## L4–L5: o corte na réplica, três vezes

`producao` → banco novo, pelo mesmo caminho da janela (`CutoverTest schema`, `scripts/cutover.py`, `CutoverTest triggers`), em `corte`, `corte2` e `corte3`. Em todos: **0 diferença de esquema e 0 de dados** entre a origem e o destino (54 tabelas, 633 linhas fora o histórico, SHA-256 por tabela, contadores e FKs sem órfã). Cópia em 12–13 s. Os seis contadores foram preservados (`access_audit` 201 com 194 linhas; `external_shipment` 2, `production_order` 3, `production_stage_report` 4, `removed_record` 2, `stock_movement` 25).

## L6: cada versão recusa o banco da outra, sem deixar rastro

| Ensaio | Resultado |
|---|---|
| API nova sobre o banco antigo (`legado`) | recusa: `Found non-empty schema(s) ... but no schema history table` |
| Flyway antigo (`db/migration` de `origin/master`) sobre o banco novo (`corte3`) | recusa com a mesma mensagem |
| Depois das recusas | `legado` sem `flyway_history_*`, `corte3` sem `flyway_schema_history`: nada foi criado |

Achado do primeiro ensaio, corrigido no PR: com dois históricos no mesmo banco, o Flyway do módulo `erp` via as tabelas da plataforma e recusava migrar (a instalação do zero também quebraria). Só a plataforma mantém a recusa; os módulos seguintes começam o histórico numa linha de base V0 (`SchemaModule.configure`).

## L7: a API nova lê o banco cortado

`RecentUpgradeTest` (modo `check`, `ERP_DEMO=false`) sobre `corte`: os dois históricos sem pendência e na última versão, a contagem de cada tabela igual à de `producao`, e o quadro de execução e o extrato de materiais de cada unidade lidos sem erro. 3 testes aprovados.

## L8–L10: verificação do projeto

| Estágio | Resultado |
|---|---|
| Fast (ruff, ktlint, detekt, arquitetura, unitários) | aprovado |
| Integration, MariaDB 11.8.10 | `upgrade.ps1` ensaia o corte a partir de `origin/master` (legado + demonstração → baselines): legado ≡ corte e instalação do zero ≡ corte, **0 diferença** nas duas; suíte de integração com 202 testes, 0 falha |

## L11–L12: a ferramenta da janela, de ponta a ponta

| Passo de `scripts/cutover.ps1` | Resultado |
|---|---|
| `Pull` (produção às 18:56, só leitura; o arquivo temporário do servidor é apagado) | 55 tabelas com contagem e `CHECKSUM TABLE … EXTENDED` iguais entre o servidor e `producao` |
| `Cut` | 0 diferença de esquema e de dados entre `producao` e `corte` |
| `Reads` | 3 testes aprovados |
| `Ship`, ensaiado na réplica (o banco novo do servidor depende do CWP) | dump do `corte` sem `DEFINER` (0 restantes) restaurado num banco vazio: 56 tabelas com contagem e `CHECKSUM` iguais ao `corte`, 43 gatilhos e 18 visões, e 0 diferença de esquema e de dados contra `producao` |

**Cadeia de prova da janela:** servidor antigo ≡ `producao` (CHECKSUM) ≡ `corte` (retrato de esquema e dados) ≡ servidor novo (CHECKSUM). Nenhum registro do cliente fica para trás.

## Auditoria lado a lado: produção × site local migrado (04/12, 19:24–19:35)

O site local (`erp-corte-local`, porta 18080) subiu sobre uma cópia do `corte`, com a API desta revisão (`ERP_DEMO=false`). A API só validou os dois históricos (V3), sem migrar nada. Para o login local, o cliente e as contas da cópia passaram a usar o Keycloak local, e `joao.otavio` e `eder.araujo` foram ligados aos usuários do realm local. Esse ajuste existe só na cópia local e não vai para produção. Na produção, o login foi o do dono, só com leituras.

| Verificação | Resultado |
|---|---|
| As 12 telas do menu (texto completo) | 10 idênticas; em Painel do turno e Planejamento muda só "Última atualização" (hora da consulta) |
| Permissões: ficha de cada uma das 13 pessoas, Perfis, Equipes, Histórico de acessos | idênticos |
| API: 172 respostas GET da mesma conta (listas e cada OS, execução, recebimento, material e extrato, compra, reposição, produto e versão, ficha publicada, custos, capacidade, pessoa e prévia, setor, catálogo, painéis) | 164 iguais byte a byte; nas outras 8 muda só o carimbo `asOf` (hora da consulta) ou o rótulo " (Removido)" |

O rótulo " (Removido)" aparece em produção, no Kanban, nos apontamentos e na execução da OS nº 2, em três apontamentos de uma conta antiga do João que já foi removida. No local o rótulo some, porque o ajuste de login trocou o emissor das contas. Na cópia fiel (`corte`), o apontamento aponta para essa conta removida, como em produção.

**Nenhum dado diferente entre a produção e o banco migrado.**

## Janela em produção (04/12, 21:40–21:55)

**Antes da janela (incidente).** O Deploy ERP do merge (#38) foi aprovado às 21:27, antes do corte. A execução foi cancelada às 21:28:25, mas o servidor já tinha puxado o pacote às 21:28:18. A API nova recusou o banco antigo (sem `flyway_history_platform`), como previsto no ADR 0011, e o `deploy_release.py` devolveu a release anterior às 21:30:19. **API fora do ar por cerca de 2 minutos; nenhum dado alterado:** nenhuma tabela criada, o `flyway_schema_history` com o último registro às 16:09, as mesmas 17 contas.

| Passo | Hora | Resultado |
|---|---|---|
| Banco novo | 21:35 | `mundoluf_bd02` criado no CWP, `utf8mb4_nopad_bin`. Privilégios iguais aos do `mundoluf_bd01` (`show grants`): `mundoluf_u01` completo; `mundoluf_app` com SELECT, INSERT, UPDATE, DELETE, CREATE TEMPORARY TABLES, LOCK TABLES e EXECUTE. O CWP omitiu alguns privilégios ao associar as contas; a tela de edição de privilégios os gravou. |
| 1. API parada | 21:40:40 | `/api/ready` 503 |
| 2. Pull | 21:41 | servidor antigo ≡ `producao`: 55 tabelas, contagem e CHECKSUM iguais |
| 3. Cut | 21:44 | `producao` × `corte`: 0 diferença de esquema, 0 de dados |
| 4. Reads | 21:46 | `RecentUpgradeTest` (modo `check`): históricos em dia, contagens da produção, leitura de cada unidade |
| 5. Ship | 21:47 | `corte` ≡ `mundoluf_bd02`: 56 tabelas (as 55 menos `flyway_schema_history`, mais os dois históricos novos), contagem e CHECKSUM iguais. Com a conta de dados: 43 gatilhos, 18 visões, 17 contas, 1 tenant, como no banco antigo |
| 6. `api.env` | 21:47 | `diff` com o backup (`api.env.bak-20261204214727`): só `DB_URL` → `mundoluf_bd02` e a remoção de `SPRING_FLYWAY_LOCATIONS` |
| 7. Deploy ERP | 21:49:58 | nova tentativa da execução cancelada (#153), aprovada pelo dono; release `59da086` ativa, 0 reinícios, `ready: true`. O Flyway só validou: a última escrita no banco novo é a do Ship (21:47) |
| 8. Login e leituras | 21:52 | login do dono com a conta e a senha de sempre, sem troca de senha, na tela de sempre. `/api/ready/detail`: 7 migrações (plataforma 3, ERP 4 com a linha de base V0). 168 GET da varredura da auditoria: 164 com 200; os 4 com 404 são combinações que a varredura monta e a regra recusa (custo de intermediário de OS que não abastece intermediário; um produto consultado como material) |

O `mundoluf_bd01` ficou intocado e é o caminho de volta; fica guardado por 1 semana, até 11/12/2026, junto do dump da janela em `.erp-local/replica/`; depois é apagado no CWP.
