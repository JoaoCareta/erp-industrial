# Excluir versão da ficha: plano de construção

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** o administrador exclui uma versão de produto, subproduto ou peça e ela some das listas, sem mexer nas OS já criadas; o cadastro publicado que nunca foi usado sai inteiro.

**Architecture:** tabela `removed_publication` (só inclusão) e visão `current_publication` (as publicações menos as excluídas) em `db/erp`. As leituras de lista e de "última versão" da Engenharia trocam `publication` por `current_publication`; as leituras por número ficam na tabela inteira. A exclusão grava a linha e tenta apagar a publicação: a chave estrangeira da OS decide se o corpo fica. A criação da OS lê a versão travada e recusa a excluída.

**Tech Stack:** Kotlin, Spring MVC, JdbcTemplate, MariaDB, Flyway; React e TypeScript.

**Spec:** `docs/superpowers/specs/2026-12-15-excluir-versao-da-ficha-design.md`

## Global Constraints

- Permissão: `engineering.edit` e `admin.open`, no grupo inteiro, como `DELETE /catalog/{kind}/{id}`.
- O número não volta: próxima versão = maior entre `publication` e `removed_publication`, mais um.
- Publicação continua imutável: o gatilho de alteração não muda; o de exclusão aceita só a versão que está em `removed_publication`.
- Recusa da OS nova: "A V2 desta ficha foi excluída. Escolha outra versão."
- Recusa da única versão citada: "Esta é a única versão da ficha de SUB-10, usada em outras fichas ou em versões guardadas para as OS. Publique outra antes de excluir esta."
- Confirmação (prévia aprovada): título "Excluir a V2 de Vila Natalina?"; texto "Ela sai da Engenharia, da Nova OS e de Custos, e não volta. As OS já criadas com a V2 continuam abrindo normalmente."; na ficha de peça, mais "Os produtos publicados com ela seguem com ela até serem publicados de novo."; botões "Excluir versão" e "Manter versão". Um texto só, com ou sem OS: vale nos dois casos e dispensa perguntar à Produção antes.
- Ordem das travas: catálogo do grupo, publicação, rascunho, cadastro. A criação da OS toca publicação e depois cadastro, nessa ordem.
- Padrão do `AGENTS.md`; migração nova nunca edita uma já publicada; contrato, tipos do front e documentos no mesmo commit da rota.

## Review Focus

1. Excluir a versão mais nova de uma peça congelada em produtos: a anterior vira a atual, e o produto que congelou a excluída aparece em Produtos desatualizados.
2. Excluir enquanto a OS é criada em outra tela: ou a OS existe e abre para sempre, ou é recusada com a frase; nunca erro 500 nem OS sem ficha.
3. OS em rascunho (não liberada) com a versão excluída: abre, libera, aponta, encerra e mostra custo.
4. Excluir a versão aberta na tela de outra pessoa: a tela dela que consultar, converter ou republicar recebe recusa legível.
5. Cadastro com todas as versões excluídas: edição começa do zero, a próxima publicação não repete número, e "Excluir cadastro" funciona.

## Task 1: Banco e regras

**Files:** Create `erp/app/src/main/resources/db/erp/V34__engineering_remove_publication.sql`, `erp/engineering/src/main/kotlin/erp/engineering/domain/Removal.kt`; Modify `domain/Republication.kt`, `domain/Catalog.kt`; Test `erp/engineering/src/test/kotlin/erp/RemovalTest.kt`, `RepublicationTest.kt`, `erp/app/src/test/kotlin/erp/VersionRemovalFlowTest.kt` (gatilho).

**Produces:**

- Tabela `removed_publication(product_id uuid, version int, removed_at datetime(6) default utc_timestamp(6), actor_subject longtext, actor_issuer longtext, primary key(product_id, version), foreign key(product_id) references item(id))`, com gatilho contra alteração. Visão `current_publication` = `publication` sem as linhas de `removed_publication`. Gatilho `immutable_publication_delete` refeito.
- `object Removal { fun requireSparable(item: Item, others: Int, cited: Boolean); fun requireCurrent(version: Int, removed: Boolean); fun target(item: Item, version: Int): String }` (as duas recusas e o texto da auditoria "código · nome · V2").
- `Republication.outdated`: versão congelada **diferente** da atual.

- [ ] Testes de domínio: única versão citada recusa, única não citada aceita, uma entre duas citada aceita; OS nova com excluída recusa com a frase; congelada maior ou menor que a atual está desatualizada.
- [ ] Teste do banco: apagar publicação fora de `removed_publication` falha com "Publicações são imutáveis"; dentro, apaga; alterar continua barrado.
- [ ] Ver falhar, implementar, ver passar, commit.

## Task 2: Leituras pela visão

**Files:** Modify `JdbcSheetRepository.kt`, `JdbcItemSheetRepositories.kt`, `JdbcCompositionReads.kt`, `JdbcMaterialReferenceRepository.kt`, `TableOwnershipTest.kt`.

Na visão: `versions` (as duas), `kitPublications`, `publishedProducts`, `publishedSubproducts`, `latest` (as duas), `frozen`, `citing`, `latestPublication` (uso de material, acabados), `inSubproductSheet`. Na tabela inteira: `publication(version)`, `publications(versions)`, `publishedVersion(draft)`, `OPEN_DRAFT`, `subproducts` (a saída publicada continua subproduto). `nextVersion` olha as duas tabelas.

- [ ] Teste de fluxo: com V1, V2 e V3 publicadas e a V3 em `removed_publication`, as listas de Engenharia, Nova OS, Custos e Planejamento trazem V1 e V2, a atual é a V2 e a próxima publicação é a V4.
- [ ] `QueryChecks` (`readsUseAKey`, `noQueryPerRow`) nas leituras trocadas.
- [ ] Ver falhar, implementar, ver passar, commit.

## Task 3: Excluir a versão

**Files:** Create `application/SheetRemoval.kt`, `adapters/persistence/JdbcSheetRemovals.kt`; Modify `adapters/web/EngineeringControllers.kt`, `PartSheetController.kt`, `platform/access-api/.../Authorization.kt` (`SHEET_REMOVE("engineering.sheet.remove")`); Test `VersionRemovalFlowTest.kt`, `CommandRacesTest.kt`, `ContractTest`, `TenantIsolationTest.kt`.

**Produces:**

- `interface SheetRemovalRepository { fun lock(product: UUID, version: Int): UUID?; fun removed(product: UUID, version: Int): Boolean; fun citedElsewhere(group: GroupId, item: UUID): Boolean; fun remove(product: UUID, version: Int, draft: UUID, actor: Actor): Boolean }` (`lock` devolve o rascunho de origem; `remove` devolve se apagou de vez).
- `SheetRemovalService.remove(group, plant, kind, product, version, actor)`: trava do catálogo, versão travada, repetição responde como a primeira, recusa da única citada, exclusão, auditoria, `CatalogChanged`.
- `DELETE /api/units/{plant}/products/{product}/versions/{version}`, `/subproducts/{subproduct}/…`, `/parts/{part}/…` → 204.

- [ ] Fluxo: sem OS, publicação e rascunho apagados e nenhum rascunho em aberto; com OS, corpo guardado; nos três tipos; repetir dá 204; versão que nunca existiu dá 404; sem `admin.open` dá 403; outra unidade não alcança; auditoria com código, nome, versão e se foi apagada.
- [ ] Corridas: duas exclusões; exclusão × publicação.
- [ ] Ver falhar, implementar, ver passar, commit (com `openapi.json` e tipos).

## Task 4: OS e Planejamento

**Files:** Modify `erp/engineering-api/.../EngineeringApi.kt` (`ProductionCatalog.lockSheet(group, product, version)`: trava compartilhada e recusa da excluída), `EngineeringServices.kt`, `OrderLifecycle.create` (usa `lockSheet` só quando a OS ainda não existe, para a repetição continuar idempotente), `erp/production-api/.../ProductionApi.kt` (`ProductionOrders.openVersions(plant): Set<SheetVersion>`), `PartPlanning.products` (soma as excluídas com OS aberta, `removed = true`); Test `VersionRemovalFlowTest.kt`, `CommandRacesTest.kt`.

- [ ] Fluxo: OS em rascunho e OS liberada com a versão excluída seguem até o encerramento com custo; a separação no Planejamento acha a versão marcada; encerrada a última OS, ela some; OS nova recusa com a frase; repetir a criação da OS antiga devolve a mesma OS.
- [ ] Corrida: exclusão × criação de OS, nas duas ordens.
- [ ] Ver falhar, implementar, ver passar, commit.

## Task 5: Excluir cadastro publicado

**Files:** Modify `EngineeringServices.kt` (`CatalogService.remove`), `JdbcSheetRepository.kt` (`mentions` ignora as fichas do próprio cadastro), `JdbcCatalogRepository.kt`; Test `VersionRemovalFlowTest.kt`, `CommandRacesTest.kt`.

Trava as publicações antes do cadastro. Com OS, estoque, compra ou venda, nada é apagado e a recusa é a de hoje ("… já foi usado em outros registros…").

- [ ] Fluxo: produto, peça e subproduto publicados e nunca usados saem com versões, rascunhos e linhas de `removed_publication`; citado em ficha de outro cadastro recusa; com OS recusa e nada some.
- [ ] Corrida: excluir cadastro × criar OS.
- [ ] Ver falhar, implementar, ver passar, commit.

## Task 6: Tela

**Files:** Create `frontend/packages/engineering/src/components/RemoveVersion.tsx`; Modify `api.ts`, `SheetPage.tsx`, `ItemSheetPage.tsx`, `useProductSheet.ts`, `useItemSheet.ts`, seletor de versão do Planejamento; Test `frontend/tests/remove-version.test.tsx`, `frontend/e2e/engineering.spec.ts`.

`RemoveVersion({ name, version, note, remove })`: botão "Excluir V2" ao lado de "Editar composição", só com versão em consulta, sem edição aberta, `engineering.edit` e `admin.open`. Depois da exclusão a tela relê as versões, mostra a atual (ou o estado sem ficha) e diz "V2 excluída."; a recusa aparece no lugar das outras mensagens da ficha. No Planejamento, "V2 (excluída)".

- [ ] Testes: só o administrador vê; cancelar não envia; confirmar envia e mostra a atual; última versão leva ao estado sem ficha; recusa mostrada; nos três tipos de ficha.
- [ ] E2E: publicar V2 errada, excluir, e a Nova OS só oferecer a V1.
- [ ] Ver falhar, implementar, ver passar, commit.

## Task 7: Documentos e verificação

- [ ] `docs/adr/0020-versao-publicada-pode-ser-excluida.md` (revisa a 0004), `docs/comportamento/engenharia.md`, `producao.md`, `planejamento.md`, `docs/glossario.md`, retratos, inventário, mapa e grafo.
- [ ] Validação como usuário no sistema local, revisão independente, `Fast` e `-Stage All -Base origin/master`.
