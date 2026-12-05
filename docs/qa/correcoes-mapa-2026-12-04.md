# QA das correções do mapa (Fase C), 04/12/2026

Branch `feature/correcoes-mapa`, sobre o master `59da086` (merge do PR #38). Fonte das decisões: seção "Decisões do usuário" de [estranhezas.md](modularizacao/estranhezas.md). Esta branch não vira PR: a ponta dela é a base da Fase 0 de [plano-modularizacao.md](../plano-modularizacao.md).

## Itens entregues

Um commit por item, com teste antes do código e a linha correspondente de `docs/comportamento/` atualizada.

| Grupo | Itens |
|---|---|
| Tela e texto | B1, B2, B9, B10, B11, B13, B14, B15, B16, B17, B18 |
| Dado e cálculo | B4, B5, B6, B7, B8 |
| Contrato | B19 a B22 (`openapi.json`), B23 (`Shipment.remaining` sai) |
| Catálogo | C1 (tela e rota de concessões operacionais removidas), A1/C13 (`admin.teams`, `admin.grants`, `admin.delegate`), C2 (`orders.report`), C3 (`*.data.people` de Compras, Planejamento e Terceiros) |
| Autorização | B3 (`orders.correct.unit`), A2 (`@RequiresAction` no saldo), A6/C12 (`?revision=` nos `DELETE`), C5 (R$/hora só com `costs.write`; simular nunca grava) |
| Funcionalidades | C4 (só peça da OS ligada ao cadastro e com material correspondente vai a terceiros), C6 e C7 (botões de correção do administrador), C8 (`channelId` obrigatório), C9 (`BasePriceChanged`, `StageRatesChanged`), C10 (`KitStockCorrected` com antes e depois), C11 (rascunho volta depois de recarregar e pode ser excluído), B12 (painel além do limite atualiza a cada 30 s; limite de 10 por pessoa e 200 por fábrica) |
| Testes | A4 (`outsourcing.write.unit`), A5 (`JourneyTest` sem a rota de suspensão). A3 não muda nada. |

## Migrações

| Arquivo | Item | O que faz |
|---|---|---|
| `db/platform/V4__access_remove_orders_report.sql` | C2 | apaga a chave `orders.report` gravada |
| `db/platform/V5__access_remove_people_fields.sql` | C3 | apaga as chaves `*.data.people` dos três módulos |
| `seed/demo/V2__demo_remove_orders_report.sql` | C2 | o mesmo na demonstração |
| `seed/demo/V3__demo_remove_people_fields.sql` | C3 | o mesmo na demonstração |
| `db/erp/V4__engineering_add_draft_saved_at.sql` | C11 | coluna `draft.saved_at` e índice |

O `RecentUpgradeTest` passou a aceitar, só nas três tabelas de direitos, a perda das linhas de chaves que saíram do catálogo; as demais tabelas continuam sem poder perder linha.

## Decisões tomadas na implementação

Não estavam escritas em `estranhezas.md`; ficam registradas aqui.

- **C2:** a rota de apontamento perdeu o parâmetro `view` e usa sempre as regras do Kanban (`board.open` + `board.report`).
- **C3:** a gravação continua exigindo todos os campos do módulo, que agora são só os restantes: Compras, `purchases.data.prices`; Terceiros, `outsourcing.data.costs` e `outsourcing.data.prices`.
- **C4:** a OS antiga sem `partId` gravado fica bloqueada para envio a terceiros, mesmo quando a ficha publicada identificaria a peça (leitura literal da decisão).
- **C6:** o botão aparece só para o administrador; nenhuma permissão nova.
- **C11:** ver e excluir o rascunho usam `engineering.edit`, como as rotas vizinhas; o rascunho reaparece sobre a versão publicada mais recente.

## Validação

| Passo | Comando | Resultado |
|---|---|---|
| Fast | `./scripts/verify.ps1 -Stage Fast` | verde; Vitest 38 arquivos, 369 testes |
| Integration | `./scripts/verify.ps1 -Stage Integration -DatabasePort 55441 -WebPort 18091` | 208 testes, 0 falhas; 8 pulados que rodam e passam no ensaio de upgrade (`CutoverTest`, `RecentUpgradeTest`, `ServerCollationTest`) |
| E2E | `-Stage E2E`, no painel de Terminal | 25 jornadas + histórico, 0 falhas |
| Operations | `-Stage Operations`, no painel de Terminal | 2 jornadas, 0 falhas |
| All | `./scripts/verify.ps1 -Base 59da086` | verde; JUnit 387 testes, 0 falhas, 9 pulados (os 8 acima e `AuditTrailTest#theApiAccountCannotChangeTheSchemaOrDropTheGuards`, que só roda com contas separadas, como no Integration); aceitação e catálogo verdes |
| Mutação do back | `./gradlew pitest -PmutationThreshold=90` | 95% (1535/1613), força dos testes 97% |
| Mutação do front | `npm run mutation` | 96,65% |
| Cobertura | `python scripts/coverage.py --base 59da086` | todos os módulos acima de 90%; menor: `frontend/acesso`, 98,5% de linhas e 93,8% de branches; linhas alteradas acima de 90% em todos |
| Auditoria de dependências | parte do All | 0 alta; 11 moderadas já existentes no front (`qs` via `typed-rest-client`, `@typescript-eslint`) |

A primeira passada do All reprovou em dois pontos, corrigidos antes da segunda: o catálogo de aceitação citava o nome antigo de um teste renomeado na B2 (`9e6673b`), e as linhas alteradas do front de Terceiros ficaram com 5 de 6 branches (`e61fcc0`).

## Pendências para o usuário

- O motivo do movimento de peças no Planejamento (`PlanningController.move`) não passa por `Reason.of`; a B6 não o cobre. Estranho novo, não corrigido.
- `GET …/reports` da Produção continua sem `@ScopedProjection` (marcado `**estranho:**` em `producao.md`).
- `docs/comportamento/telas-producao.md` descreve a produção de hoje e ainda diz "Material do resumo"; muda depois do deploy.
