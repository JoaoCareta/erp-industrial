# Graph Report - ERP-harness  (2026-12-04)

## Corpus Check
- 570 files · ~322,159 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 31 file(s) not represented in the graph (top: .css 13, (none) 5, .properties 5)

## Summary
- 5850 nodes · 17662 edges · 199 communities (146 shown, 53 thin omitted)
- Extraction: 99% EXTRACTED · 1% INFERRED · 0% AMBIGUOUS · INFERRED: 243 edges (avg confidence: 0.86)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `83e83dc2`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- Políticas de pessoas e estoque JDBC
- Casca do app (front)
- ProductionApi.kt
- Telas de OS (front)
- Telas de custos (front)
- Núcleo do Acesso
- Administração e planejamento (front)
- uuid
- GroupId
- Canais de venda e fatos
- Script de deploy
- Editor de pessoas (front)
- Materiais da OS (front)
- Movimento de peças
- SimulationForm.tsx
- configure_directory.py
- Catálogo de permissões
- Sheet
- Persistência do painel
- KernelInputsTest.kt
- ItemPhotoTest.kt
- Painel da fábrica (front)
- Vendas (front)
- Serviço do catálogo
- Controladores de produção
- Teste da administração de usuários
- Lint e dependências do front
- Separação para montagem
- Protótipos de precificação por canal
- Controladores da engenharia
- Sale
- Migração de banco (script)
- Painel ao vivo
- Módulos da unidade
- Política de cobertura
- PersonPolicyRepository
- coverage.py
- ProductionOrder
- Controlador de terceirização
- Regras de administração
- EngineeringTest.kt
- Pranchas de UI (PDF)
- CatalogFields.tsx
- FactDiscipline
- Jornadas E2E
- Lotes externos (domínio)
- Controlador de vendas
- Controlador da administração
- Perfis de acesso JDBC
- Controladores de custos
- AdministrationGate
- Teste de estoque
- EntryForm.tsx
- Conferência da planilha comercial
- Serviços de canais
- AccessWeb.kt
- Authority
- Teste dos canais de venda
- Deploy e operação (docs)
- Mutação noturna (CI)
- Controlador do catálogo
- Desligamento de cliente (scripts)
- UnitProjectionGuard
- money
- Contrato OpenAPI
- Flyway e prontidão
- Tratamento de erros HTTP
- Controlador de planejamento
- production.test.tsx
- Controlador de compras
- Conferência da planilha de operação
- Login por cliente (tenant)
- DomainRulesTest.kt
- Segurança OIDC
- Regressão do extrato de estoque
- Identidade no diretório
- Planejador de laser (front)
- Repositório de lotes externos
- AGENTS.md e template de PR
- Núcleo: ValueJson
- Testes: BoundariesTest
- Scripts: rotate_secrets
- Acesso: PersonIdentity
- CostServices.kt
- Custos: SalesChannel
- Scripts: common
- Docs: plano-arquitetura-alvo
- Engenharia: sheet
- Acesso: JdbcPolicies
- Testes: PortContractTest
- Testes: DomainJsonContractTest
- Docs: plano-paridade-industrial
- InternalCost
- CatalogPanel.tsx
- Engenharia: materialFile
- OrderLifecycle.kt
- Projeto: PlatformNullCheckFilter
- Projeto: detekt
- Docs: versoes
- Aderência à lista do cliente — ERP Fábrica
- Engenharia: SheetEditor
- JdbcSheetRepository
- Acesso: AuthorizationService
- Testes: TenantIsolationTest
- DashboardQueries.kt
- Scripts: check_order_pdf
- CI: verify
- Projeto: README
- Scripts: test_deploy_release
- EntryIntegrityTest.kt
- LotSummary
- Front: stryker.config
- Acesso: KeycloakDirectory
- Simulation.kt
- Testes: CostRulesTest
- Readiness
- Acesso: AdministrationQuery
- JdbcStageReports
- Front: shift.spec
- Terceirização: OutsourcingService
- Testes: ResponseContractTest
- restore_test_database.py
- DomainError
- CI: verify (2)
- Testes: OutsourcingRulesTest
- Glossário
- Docs: plano-fundacao-acesso-engenharia
- advisories.py
- AGENTS.md — Trabalho no ERP Industrial
- PublishedBodyTest.kt
- ClientAddress.kt
- Docs: comparacao
- Docs: montagem-detalhe-anotado
- Engenharia: cutting
- Testes: StockCategoriesTest
- LedgerRewrite.kt
- CI: verify (3)
- CI: verify (4)
- Acesso: TeamAdministrationService
- Custos: JdbcSalesChannels
- TestTenants.kt
- Acesso: JdbcTenants
- Testes: PhotoContentTest
- FoundationRulesTest.kt
- Testes: DashboardChangesTest
- Front: tsconfig
- CI: verify (5)
- Estoque: StockDomainTest
- Acesso: Ports
- PermissionRulesTest.kt
- Front: package
- Testes: PermissionKeysTest
- Testes: KernelValuesTest
- Projeto: compose
- Docs: fluxo-entrada-grupo-unidade
- Docs: terceiros-detalhe
- CI: verify (6)
- Scripts: test_deploy_release (2)
- Projeto: compose (2)
- Projeto: compose (3)
- Docs: 0001-leitura-por-sql-direto
- Docs: 0010-toda-acao-e-atomica
- Testes: ServerCollationTest
- Projeto: compose (4)
- CI: verify (7)
- CI: verify (8)
- Projeto: Application
- onboard_tenant.py
- Projeto: compose (5)
- Projeto: compose (6)
- Testes: FactDiscipline
- Docs: galeria
- Front: package (2)
- Front: .prettierrc
- Núcleo: schema.d
- Front: tsconfig.test
- CI: verify (9)
- Projeto: compose (7)
- Projeto: compose (8)
- Front: user-administration.spec
- CI: verify (10)
- Infra: corte
- Engenharia: ItemPhotoField
- CI: verify (11)
- CI: verify (12)
- Projeto: ficha-canais-de-venda
- Front: vite-env.d
- Infra: verify-app-user

## God Nodes (most connected - your core abstractions)
1. `PlantId` - 775 edges
2. `GroupId` - 276 edges
3. `Actor` - 252 edges
4. `react` - 129 edges
5. `useApi()` - 109 edges
6. `PlantAccess` - 96 edges
7. `Permission` - 90 edges
8. `ensure()` - 89 edges
9. `RequiresAction` - 85 edges
10. `useRead()` - 79 edges

## Surprising Connections (you probably didn't know these)
- `10. Documentação no mesmo PR` --semantically_similar_to--> `Checklist do PR`  [INFERRED] [semantically similar]
  AGENTS.md → .github/pull_request_template.md
- `PDF requirements (pypdf)` --conceptually_related_to--> `Impressão da OS (PDF com assinatura por linha)`  [AMBIGUOUS]
  scripts/pdf-requirements.txt → docs/conferencia-planilha-producao.md
- `AGENTS.md — Trabalho no ERP Industrial` --references--> `ADR 0007 Piso de mutação`  [EXTRACTED]
  AGENTS.md → docs/adr/0007-piso-de-mutacao.md
- `README ERP Industrial` --references--> `ADR 0007 Piso de mutação`  [EXTRACTED]
  README.md → docs/adr/0007-piso-de-mutacao.md
- `AGENTS.md — Trabalho no ERP Industrial` --references--> `Catálogo de versões`  [EXTRACTED]
  AGENTS.md → docs/versoes.md

## Import Cycles
- None detected.

## Hyperedges (group relationships)
- **Travas do dono do dado (ADR 0010)** — docs_adr_0010_toda_acao_e_atomica_plantlock_lock, docs_adr_0010_toda_acao_e_atomica_administrationgate_lockedgroup, docs_adr_0010_toda_acao_e_atomica_sheetrepository_lockcatalog, docs_adr_0010_toda_acao_e_atomica_catalogrepository_lock, docs_adr_0010_toda_acao_e_atomica_productionorders_lock [EXTRACTED 1.00]
- **As dez regras do Padrão 10/10** — agents_camadas_e_fronteiras, agents_regra_de_negocio_no_dominio, agents_toda_acao_e_atomica, agents_fato_depois_da_gravacao, agents_autorizacao_declarada, agents_tipos_do_kernel, agents_leituras_limitadas, agents_codigo_limpo, agents_teste_primeiro, agents_documentacao_no_mesmo_pr [EXTRACTED 1.00]
- **Regras que dependem de quem implementa e revisa (2, 3, 7, 8)** — agents_regra_de_negocio_no_dominio, agents_toda_acao_e_atomica, agents_leituras_limitadas, agents_codigo_limpo [EXTRACTED 1.00]
- **Testes do harness** — agents_boundariestest, agents_tableownershiptest, agents_portcontracttest, agents_domainjsoncontracttest, agents_factdiscipline [EXTRACTED 1.00]
- **Três alternativas de interface** — docs_ui_galeria_central_de_producao, docs_ui_galeria_estacao_de_turno, docs_ui_galeria_caderno_de_gestao [EXTRACTED 1.00]
- **Camadas e regras da arquitetura-alvo** — docs_plano_arquitetura_alvo_monolito_modular_por_contexto, docs_plano_arquitetura_alvo_shared_kernel, docs_plano_arquitetura_alvo_regras_archunit, docs_plano_arquitetura_alvo_propriedade_das_tabelas, docs_plano_arquitetura_alvo_requires_action, docs_plano_arquitetura_alvo_eventos_after_commit [EXTRACTED 1.00]
- **Fluxo de edição de taxas do canal** — output_ficha_canais_de_venda_openrateeditor, output_ficha_canais_de_venda_populaterateeditor, output_ficha_canais_de_venda_ratefields, output_ficha_canais_de_venda_finishrateedit, output_ficha_canais_de_venda_closerateeditor [EXTRACTED 1.00]
- **Conferência do ERP contra a planilha da fábrica** — docs_conferencia_planilha_comercial_doc, docs_conferencia_planilha_operacao_doc, docs_conferencia_planilha_producao_doc, docs_validacao_planilha_fabrica_doc, docs_conferencia_planilha_comercial_planilha_erp_fabrica_master, docs_conferencia_planilha_comercial_workbook_oracle [EXTRACTED 1.00]
- **Fluxo de entrada: login -> escolha de unidade -> tela com contexto** — docs_fluxo_entrada_grupo_unidade_login, docs_fluxo_entrada_grupo_unidade_decisao_qtd_fabricas, docs_fluxo_entrada_grupo_unidade_uma_fabrica, docs_fluxo_entrada_grupo_unidade_varias_fabricas, docs_fluxo_entrada_grupo_unidade_cabecalho_contexto [EXTRACTED 1.00]
- **Três direções visuais comparadas sobre as mesmas 4 telas** — docs_ui_comparacao_variante_a_central_producao, docs_ui_comparacao_variante_b_estacao_turno, docs_ui_comparacao_variante_c_caderno_gestao [EXTRACTED 1.00]
- **Receita de feature em sete passos** — docs_como_criar_feature_step1_domain, docs_como_criar_feature_step2_application, docs_como_criar_feature_step3_persistence, docs_como_criar_feature_step4_controller, docs_como_criar_feature_step5_contract, docs_como_criar_feature_step6_front, docs_como_criar_feature_step7_docs [EXTRACTED 1.00]
- **Jornada do piloto: inventário → OS → Kanban → conferência → venda** — docs_plano_piloto_fabrica_entrega_inventario_movimentos, docs_plano_piloto_fabrica_entrega_criar_liberar_os, docs_plano_piloto_fabrica_entrega_kanban_apontamento, docs_plano_piloto_fabrica_entrega_conferencia_parcial, docs_plano_piloto_fabrica_entrega_venda_painel [EXTRACTED 1.00]
- **Três propostas de UI para custos e preços** — output_precificacao_por_canal_abas_na_ficha, output_precificacao_por_canal_simulador_lateral, output_precificacao_por_canal_central_de_precos [EXTRACTED 1.00]
- **Cenário 100 placas: reserva 30, consumo 12, liberação 18** — docs_plano_mestre_cenario_reserva_consumo_parcial, docs_plano_piloto_fabrica_entrega_criar_liberar_os, docs_plano_piloto_fabrica_entrega_kanban_apontamento, docs_plano_paridade_industrial_encerramento_antecipado [INFERRED 0.85]
- **Fluxo da ordem: kanban -> ordem -> apontamento -> consumo da reserva** — docs_ui_comparacao_tela_kanban, docs_ui_comparacao_tela_ordem_producao, docs_ui_comparacao_apontamento_producao, docs_ui_comparacao_reserva_materiais [INFERRED 0.85]
- **Simulação de separação recalcula Reservadas, Livres e capacidade restante** — docs_ui_montagem_detalhe_anotado_simulacao_separacao, docs_ui_montagem_detalhe_anotado_coluna_reservadas, docs_ui_montagem_detalhe_anotado_coluna_livres, docs_ui_montagem_detalhe_anotado_capacidade_restante_card [INFERRED 0.85]
- **Fluxo entrega parcial -> conclusão -> liberação do pagamento** — docs_ui_terceiros_detalhe_entregas_parciais, docs_ui_terceiros_detalhe_status_badge, docs_ui_terceiros_detalhe_simular_entrega, docs_ui_terceiros_detalhe_regra_pagamento [INFERRED 0.85]
- **Pipeline de publicação em produção** — docs_deploy_deploy_erp_github_actions, docs_deploy_pull_release_timer, docs_deploy_recibo_hmac_versao, docs_deploy_api_ready, scripts_verify [INFERRED 0.85]
- **Três direções visuais alternativas para o mesmo ERP (login, kanban, ordem, dashboard)** — docs_ui_01_central_de_producao, docs_ui_02_estacao_de_turno, docs_ui_03_caderno_de_gestao [INFERRED 0.85]
- **Fluxo reserva inicial -> consumo -> saldo da OS** — docs_ui_01_central_de_producao_reserva_de_materiais, docs_ui_02_estacao_de_turno_material_da_ordem, docs_ui_03_caderno_de_gestao_materiais_da_ordem, docs_ui_01_central_de_producao_apontamento [INFERRED 0.85]
- **Potencial de montagem em todos os dashboards** — docs_ui_01_central_de_producao_potencial_de_montagem, docs_ui_02_estacao_de_turno_potencial_de_montagem, docs_ui_03_caderno_de_gestao_potencial_de_montagem [INFERRED 0.95]

## Communities (199 total, 53 thin omitted)

### Community 0 - "Políticas de pessoas e estoque JDBC"
Cohesion: 0.02
Nodes (21): JdbcAccountReader, JdbcTeams, PlantDirectoryService, AccountReader, TeamRepository, JdbcKitReceipts, ProductionOrders, OrderService (+13 more)

### Community 1 - "Casca do app (front)"
Cohesion: 0.02
Nodes (117): accessRevision(), AppShell(), Context, Controls(), Picker, SignOutIcon(), statusText(), UnitPicker() (+109 more)

### Community 2 - "ProductionApi.kt"
Cohesion: 0.05
Nodes (36): Consumption, Execution, MaterialProgress, OrderLabel, OrderMaterial, OrderPiece, OrderView, PieceProgress (+28 more)

### Community 3 - "Telas de OS (front)"
Cohesion: 0.05
Nodes (111): Adjustment, closeOrder(), createOrder(), FinishedBalance, InternalBalance, order(), productionPaths, ReceiptLine (+103 more)

### Community 4 - "Telas de custos (front)"
Cohesion: 0.07
Nodes (70): ChannelEditor(), save(), EditorProps, EditorSlots, Field(), labels, notes, SlotOptions (+62 more)

### Community 5 - "Núcleo do Acesso"
Cohesion: 0.04
Nodes (48): JdbcAuditLog, JdbcOperationalGrantRepository, AuditedOperation, BASE_PRICE_CHANGE, CHANNEL_CHANGE, LISTING_CHANGE, ORDER_CLOSE, ORDER_RELEASE (+40 more)

### Community 6 - "Administração e planejamento (front)"
Cohesion: 0.06
Nodes (71): keyOf(), PriceSimulation(), kinds, ManagementIndicator(), Posting, Postings(), PostingsProps, Props (+63 more)

### Community 7 - "uuid"
Cohesion: 0.04
Nodes (59): MaterialReference, StockItemReference, StockMaterialUse, ItemPhotoRepository, newDraft(), PublicationAuthor, PublicationRecord, PublishedProductRow (+51 more)

### Community 8 - "GroupId"
Cohesion: 0.04
Nodes (23): JdbcAccountNames, AccountName, AccountNames, JdbcMaterialReferenceRepository, CatalogEntry, CatalogLookup, ItemPhoto, ProductionCatalog (+15 more)

### Community 9 - "Canais de venda e fatos"
Cohesion: 0.04
Nodes (31): AdministrationChanged, RecordScope, ActiveSalesChannel, ChannelChanged, ListingChanged, SalesChannelDirectory, SaleTerms, BoardFinanceQuery (+23 more)

### Community 10 - "Script de deploy"
Cohesion: 0.06
Nodes (29): atomic_write(), check_configured_directory(), copy_asset(), current_lib(), deployment_paths(), fetch(), promote(), restart_api() (+21 more)

### Community 11 - "Editor de pessoas (front)"
Cohesion: 0.04
Nodes (96): accessPaths, administrationPaths, AuditPage, decideGrant(), GrantPage, saveDirectoryEntry(), TeamMember, AccessHistory() (+88 more)

### Community 12 - "Materiais da OS (front)"
Cohesion: 0.08
Nodes (48): displayQuantity(), groupThousands(), isPage(), Page, PageNav(), usePagedRead(), withCursor(), commandPaths (+40 more)

### Community 13 - "Movimento de peças"
Cohesion: 0.06
Nodes (21): JdbcPieceMovements, PartMoveService, PartPlanning, PieceMovements, Capacity, counted(), KitPart, PartBalance (+13 more)

### Community 14 - "SimulationForm.tsx"
Cohesion: 0.09
Nodes (50): submit(), submit(), CostedProduct, costPaths, estimateInternalCost(), internalOrder(), Quote, saveBasePrice() (+42 more)

### Community 15 - "configure_directory.py"
Cohesion: 0.08
Nodes (26): add_account_attribute(), admin_otp(), apply_profile(), build_flow(), configure(), configure_second_factor(), endpoints(), executions() (+18 more)

### Community 16 - "Catálogo de permissões"
Cohesion: 0.03
Nodes (58): Permission, ADMIN_DELEGATE, ADMIN_GRANTS, ADMIN_OPEN, ADMIN_TEAMS, BOARD_COSTS, BOARD_MARGIN, BOARD_OPEN (+50 more)

### Community 17 - "Sheet"
Cohesion: 0.06
Nodes (22): Composition, fits(), MaterialLine, PieceLine, Sheet, SheetLimits, StockOutput, command() (+14 more)

### Community 18 - "Persistência do painel"
Cohesion: 0.06
Nodes (21): JdbcDashboard, ReportGate, ManagementEntry, ManagementLedger, ManagementPeriod, ShiftEvent, ShiftEventLog, ShiftEventRow (+13 more)

### Community 19 - "KernelInputsTest.kt"
Cohesion: 0.13
Nodes (6): reais(), isMoneyText(), Login, moneyText(), Text, KernelInputsTest

### Community 21 - "Painel da fábrica (front)"
Cohesion: 0.08
Nodes (47): AssemblyCapacity, AssemblyProduct(), LimitingPart(), CurrentSituation(), Lot, Material, Materials(), Service (+39 more)

### Community 22 - "Vendas (front)"
Cohesion: 0.05
Nodes (83): dispatchLot(), lot(), outsourcingPaths, registerReturn(), registerSupplement(), History(), LotDetail(), LotQuantities() (+75 more)

### Community 23 - "Serviço do catálogo"
Cohesion: 0.10
Nodes (5): CatalogService, PublishedVersion, SheetService, IndustrialCostingTest, UnitFieldProjectionTest

### Community 24 - "Controladores de produção"
Cohesion: 0.11
Nodes (12): ActualMaterial, BoardPreviewController, CheckedKits, CloseOrder, CreateOrder, ExecutionController, ProductionOrderController, ReasonInput (+4 more)

### Community 26 - "Lint e dependências do front"
Cohesion: 0.06
Nodes (44): boundaries, contexts, devDependencies, eslint@10.15.0, @eslint/js@10.0.1, eslint-plugin-react-hooks@7.1.1, eslint-plugin-sonarjs@4.2.3, globals@17.14.0 (+36 more)

### Community 27 - "Separação para montagem"
Cohesion: 0.11
Nodes (7): ensureNoConflict(), AssemblyStockService, FinishedStockService, InternalStockService, ReservationService, allocateAssembly(), requireLedgerQuantity()

### Community 28 - "Protótipos de precificação por canal"
Cohesion: 0.06
Nodes (33): Ficha canais de venda (protótipo HTML), activeRate(), calculate() resultado por unidade, changeText(), channels (Shopee, Mercado Livre, TikTok Shop, SHEIN, Site próprio, WhatsApp), closeRateEditor(), configurationSnapshot(), erp-channel-flow widget (+25 more)

### Community 29 - "Controladores da engenharia"
Cohesion: 0.10
Nodes (14): JdbcCatalogRepository, CatalogRules, Item, ItemInput, Kind, CATEGORY, MATERIAL, PART (+6 more)

### Community 30 - "Sale"
Cohesion: 0.16
Nodes (6): Sale, SaleStatus, CANCELLED, CONFIRMED, LEGACY, SHIPPED

### Community 31 - "Migração de banco (script)"
Cohesion: 0.07
Nodes (22): Transferir instalação para MariaDB, QA Verificação da migração para MariaDB, column_value(), configured_host(), connections(), copy_rows(), endpoint_host(), endpoint_name() (+14 more)

### Community 32 - "Painel ao vivo"
Cohesion: 0.15
Nodes (9): Channel, CurrentDashboardController, DashboardController, FactoryChanges, FactoryRevision, CurrentRows, CurrentSituation, ManagementQuery (+1 more)

### Community 33 - "Módulos da unidade"
Cohesion: 0.11
Nodes (10): IncomingStock, ProductStockController, ReverseStock, StockController, InventoryMaterial, InventoryProduct, StockCategory, RAW (+2 more)

### Community 34 - "Política de cobertura"
Cohesion: 0.16
Nodes (5): is_merged_release(), MergedReleaseTest, UploadReleaseTest, build_bundle(), upload()

### Community 36 - "coverage.py"
Cohesion: 0.13
Nodes (6): changes(), evaluate(), executable(), module_files(), scope_metrics(), CoverageGateTest

### Community 37 - "ProductionOrder"
Cohesion: 0.04
Nodes (23): JdbcOrders, ExternalKitBacklog, FinishedBalance, KitReceiving, KitsReceived, OrderStatus, CLOSED, DRAFT (+15 more)

### Community 38 - "Controlador de terceirização"
Cohesion: 0.17
Nodes (5): OutsourcingController, ReturnInput, ShipmentInput, SupplementInput, ensureNotNull()

### Community 39 - "Regras de administração"
Cohesion: 0.12
Nodes (13): MembershipChange, PersonInput, ProfileScope, SECTORS, UNIT, ruleChanges(), SectorInput, TeamInput (+5 more)

### Community 41 - "Pranchas de UI (PDF)"
Cohesion: 0.07
Nodes (34): Central de Produção (UI board), Registrar apontamento, Dashboard industrial, Detalhe da ordem OS-0248, Estoque físico / reservado / disponível, Etapas do roteiro (Pendente, Corte, Pintura, Serv. externo, Montagem, Concluído), Ficha técnica versionada (v3), Kanban de produção (+26 more)

### Community 42 - "CatalogFields.tsx"
Cohesion: 0.23
Nodes (15): ActiveCheckbox(), activeOptions(), CatalogEntry(), dimensions, Feedback, NewUnitDialog(), ReferenceSelects(), SaveFeedback() (+7 more)

### Community 43 - "FactDiscipline"
Cohesion: 0.09
Nodes (6): CatalogChanged, FactDiscipline, FactDisciplineTest, FactRehearsal, UseCase, WriteCounter

### Community 45 - "Jornadas E2E"
Cohesion: 0.16
Nodes (10): addCatalogItem(), countingUnit(), finishRouting(), loginToFactory(), Channel, releaseKitOrder(), prepareVillage(), Movement (+2 more)

### Community 46 - "Lotes externos (domínio)"
Cohesion: 0.10
Nodes (13): JdbcExternalLots, PendingBalance, ContractUnit, KIT, PIECE, Delivery, Dispatch, ExternalLot (+5 more)

### Community 47 - "Controlador de vendas"
Cohesion: 0.16
Nodes (15): PlantAccess, AdjustmentInput, CancellationInput, DispatchInput, InspectionInput, kits(), OpeningCorrectionInput, OpeningInput (+7 more)

### Community 48 - "Controlador da administração"
Cohesion: 0.14
Nodes (3): UserAdministrationController, RevisionInput, currentActor()

### Community 49 - "Perfis de acesso JDBC"
Cohesion: 0.10
Nodes (6): JdbcProfiles, ProfileRepository, ProfileAdministrationService, AdminProfile, PersonRecord, ProfileInput

### Community 50 - "Controladores de custos"
Cohesion: 0.12
Nodes (8): BasePrice, ChannelController, ChannelView, CostingController, CostProduct, EstimateCorrection, InternalCostController, visibleFields()

### Community 51 - "AdministrationGate"
Cohesion: 0.07
Nodes (21): AdministrationGate, AuditAction, ACCESS_GRANT, ACCESS_PROFILE, ACCESS_REVOKE, ACCESS_RULE, ACCOUNT_CREATE, ACCOUNT_PASSWORD_RESET (+13 more)

### Community 53 - "EntryForm.tsx"
Cohesion: 0.06
Nodes (60): receiveKits(), FinishedKitReceipt(), receive(), FormProps, Props, ReceiptForm(), Totals(), send() (+52 more)

### Community 55 - "Serviços de canais"
Cohesion: 0.16
Nodes (4): missingChannel(), SalesChannelRepository, SalesChannelService, ChannelSettings

### Community 56 - "AccessWeb.kt"
Cohesion: 0.05
Nodes (21): AccessWebConfiguration, HandlerMethodArgumentResolver, HandlerInterceptor, AccountsController, GrantDecisionRequest, OperationalAccessController, UnitProjectionGuard, UnitModule (+13 more)

### Community 57 - "Authority"
Cohesion: 0.09
Nodes (13): Authority, Capability, PEOPLE_DELEGATE, PEOPLE_DELETE, PEOPLE_PREVIEW, PEOPLE_WRITE, PROFILES_DELETE, PROFILES_WRITE (+5 more)

### Community 59 - "Deploy e operação (docs)"
Cohesion: 0.10
Nodes (19): /api/ready e /api/ready/detail, Correção de checksums Flyway V19/V43 do piloto, configure_directory.py / cliente erp-directory, Job Deploy ERP (GitHub Actions), Publicação da Mundo Eduk (deploy), "Esqueceu sua senha?" via SMTP do realm, Histórico de acessos e log erp.audit, Keycloak realm industrial (+11 more)

### Community 60 - "Mutação noturna (CI)"
Cohesion: 0.08
Nodes (29): name, runs-on, steps, name, runs-on, steps, jobs, backend (+21 more)

### Community 61 - "Controlador do catálogo"
Cohesion: 0.14
Nodes (6): CatalogController, EditRequest, ItemRequest, PhotoRequest, publishedVersion(), SheetController

### Community 62 - "Desligamento de cliente (scripts)"
Cohesion: 0.12
Nodes (10): connection(), export(), main(), OffboardError, query(), set_active(), Completed, FakeKeycloak (+2 more)

### Community 63 - "UnitProjectionGuard"
Cohesion: 0.12
Nodes (5): Administration, Handlers, Orders, Stock, UnitProjectionGuardTest

### Community 65 - "Contrato OpenAPI"
Cohesion: 0.08
Nodes (4): MaterialLedgerService, ContractTest, RecentUpgradeTest, TableOwnershipTest

### Community 67 - "Tratamento de erros HTTP"
Cohesion: 0.16
Nodes (6): decimalText(), ErrorBody, ErrorHandler, materialQuantity(), positiveDecimal(), WebErrorsTest

### Community 68 - "Controlador de planejamento"
Cohesion: 0.17
Nodes (5): RequiresAction, PieceMove, PlanningController, SeparateKits, integerAtLeast()

### Community 69 - "production.test.tsx"
Cohesion: 0.15
Nodes (16): useAccountContext(), refresh(), forgetPlant(), key(), rememberedPlant(), rememberPlant(), Unit, click() (+8 more)

### Community 70 - "Controlador de compras"
Cohesion: 0.12
Nodes (4): Authorizer, PurchaseController, PurchaseInput, BusinessDate

### Community 72 - "Login por cliente (tenant)"
Cohesion: 0.15
Nodes (6): TenantController, TenantLoginQuery, TenantAddress, TenantLogin, TenantLogins, TenantLoginsTest

### Community 73 - "DomainRulesTest.kt"
Cohesion: 0.04
Nodes (24): PartEntry, ofMaterials(), PriceMethod, AVERAGE, LAST, PurchaseRecorded, PurchaseReversed, PurchaseQuery (+16 more)

### Community 74 - "Segurança OIDC"
Cohesion: 0.11
Nodes (3): Security, TenantAuthentication, TrustedIssuers

### Community 75 - "Regressão do extrato de estoque"
Cohesion: 0.17
Nodes (3): LedgerEntry, Step, StockLedgerRegressionTest

### Community 76 - "Identidade no diretório"
Cohesion: 0.12
Nodes (5): DirectorySettings, OwnInstallation, TenantRealm, DirectoryIdentityTest, TenantRepository

### Community 77 - "Planejador de laser (front)"
Cohesion: 0.18
Nodes (19): columns, format, LaserLoad(), LaserPlanner(), Load(), Row(), kindLabels, cutCapacity() (+11 more)

### Community 78 - "Repositório de lotes externos"
Cohesion: 0.18
Nodes (4): ExternalLotRepository, LotLabel, OutsourcingService, Shipment

### Community 79 - "AGENTS.md e template de PR"
Cohesion: 0.07
Nodes (29): Template de PR, Checklist do PR, Como foi verificado, contract/domain-json.txt, O que muda, frontend/src/shared/api/schema.d.ts (npm run api:types), TARGET_CORE_VERSIONS (migrate_database.py), AdministrationGate.done (+21 more)

### Community 80 - "Núcleo: ValueJson"
Cohesion: 0.15
Nodes (3): keyedEnums(), ShownText, ValueJson

### Community 82 - "Scripts: rotate_secrets"
Cohesion: 0.16
Nodes (13): database(), read_env(), ready(), restart(), rotate(), RotationError, set_password(), unquote() (+5 more)

### Community 83 - "Acesso: PersonIdentity"
Cohesion: 0.17
Nodes (6): PersonAdministrationService, DirectoryChange, PersonIdentity, AdminPerson, requireRevision(), staleRecord()

### Community 84 - "CostServices.kt"
Cohesion: 0.07
Nodes (16): JdbcInternalCosts, JdbcStageRates, InternalCostEstimated, CostingService, InternalCostLedger, InternalCostRepository, InternalCostService, StageRateRepository (+8 more)

### Community 85 - "Custos: SalesChannel"
Cohesion: 0.23
Nodes (15): applyTo(), ChannelChange, ChannelRates, ListingChange, RatesChange, Replacement, SalesChannels, channelChangesValidateNameAndRatesBeforeSaving() (+7 more)

### Community 86 - "Scripts: common"
Cohesion: 0.09
Nodes (23): QA A1 · Equipe, setor e unidade, Seleção persistida da unidade do regional, Cadastros de Engenharia (categoria, unidade, material, peça, produto), QA E1 · Cadastros de Engenharia, QA E2 · Histórico de fichas e roteiros, Versionamento de fichas e roteiros (V1/V2), QA F1 · Instalação reproduzível, Instalação reproduzível (setup/up/down) (+15 more)

### Community 87 - "Docs: plano-arquitetura-alvo"
Cohesion: 0.12
Nodes (18): Plano de conformidade arquitetural (DDD, Clean Architecture, Clean Code), Agregado ProductionOrder com enum OrderStatus, ktlint, detekt, ESLint, Prettier, Arquitetura-alvo do frontend (app/, shared/, contextos), Idempotent<T> replayOrConflict, Agregado MaterialAccount (livro-razão de estoque), MaterialQuantity / KitCount / Money (objetos de valor), Propriedade das tabelas por contexto (TableOwnershipTest) (+10 more)

### Community 88 - "Engenharia: sheet"
Cohesion: 0.12
Nodes (25): DraftRef, productVersion(), productVersions(), publishDraft(), saveDraft(), PublishedSheet(), activeOptions(), ProductSheet() (+17 more)

### Community 89 - "Acesso: JdbcPolicies"
Cohesion: 0.11
Nodes (3): JdbcPolicyRepository, PolicyRepository, RevisionFacts

### Community 90 - "Testes: PortContractTest"
Cohesion: 0.15
Nodes (4): JdbcPlantSectors, PlantSector, PlantSectors, PortContractTest

### Community 92 - "Docs: plano-paridade-industrial"
Cohesion: 0.09
Nodes (32): Cenário: 100 placas, reservar 30, consumir 12 (88/18/70), Plano do painel geral da fábrica e entrada de intermediários, Critério de custeio e rateio por ordem de lançamento, Entrada da produção interna (intermediário, custo provisório), Movimentos do período, Painel do turno, Fuso por fábrica (plant_calendar.time_zone), Situação atual (materiais a repor, produção por etapa, capacidade, terceiros) (+24 more)

### Community 94 - "CatalogPanel.tsx"
Cohesion: 0.19
Nodes (23): itemPhotoPath(), loadCatalog(), materialCatalogs(), saveItem(), Props, Props, EngineeringPage(), useRun() (+15 more)

### Community 95 - "Engenharia: materialFile"
Cohesion: 0.17
Nodes (15): MaterialPreview(), titles, catalogResult(), compareFile(), classify(), Comparison, CsvState, endField() (+7 more)

### Community 96 - "OrderLifecycle.kt"
Cohesion: 0.18
Nodes (7): InternalCostGate, OrderClosed, OrderCreated, OrderReleased, OrderLifecycle, MaterialNeed, StockReservations

### Community 99 - "Projeto: detekt"
Cohesion: 0.10
Nodes (19): complexity, LargeClass, LongParameterList, TooManyFunctions, allowedLines, allowedConstructorParameters, allowedFunctionParameters, ignoreDataClasses (+11 more)

### Community 100 - "Docs: versoes"
Cohesion: 0.13
Nodes (19): ADR 0007 Piso de mutação, DomainJsonContractTest, Sobreviventes equivalentes conhecidos, Pitest, PlatformNullCheckFilter, Stryker, ArchUnit 1.4.1, detekt 2.0.0-alpha.7 (+11 more)

### Community 101 - "Aderência à lista do cliente — ERP Fábrica"
Cohesion: 0.04
Nodes (46): Aderência à lista do cliente — ERP Fábrica, Entradas C/E/I (compras, externa, interna), Planejamento laser (simulador de cortes), Divergência placa verde UF vs DF, Conferência comercial e de custos com a planilha, ERP_Fabrica_Master_Menus_Completos.xlsx, Preço por canal (custo ÷ (1 − comissão − imposto − margem)), Gabarito workbook-oracle.json (+38 more)

### Community 102 - "Engenharia: SheetEditor"
Cohesion: 0.21
Nodes (15): legends(), OutputSelect(), Props, SheetEditor(), Props, QuantityInput(), SheetLineFields(), outputMaterials() (+7 more)

### Community 104 - "Acesso: AuthorizationService"
Cohesion: 0.17
Nodes (3): AuthorizationService, DenialAudit, AccessDecisionsTest

### Community 106 - "DashboardQueries.kt"
Cohesion: 0.22
Nodes (5): ChangeNotifier, PlantChangeRelay, PartMoved, PlanningQueries, PlanningWeek

### Community 108 - "CI: verify"
Cohesion: 0.29
Nodes (19): steps, steps, steps, steps, steps, steps, steps, steps (+11 more)

### Community 109 - "Projeto: README"
Cohesion: 0.09
Nodes (26): Fronteiras Acesso/Engenharia, Índice de documentação, Kanban e apontamento na mesma transação, Produção: OS fixa ficha publicada, Estoque: saldo por fábrica e extrato, Matriz de aceite (scripts/acceptance.py), /api/ready, Compose (Nginx, API, MariaDB, Keycloak) (+18 more)

### Community 111 - "EntryIntegrityTest.kt"
Cohesion: 0.08
Nodes (3): EntryIntegrityTest, JourneyTest, StageRateSettingsTest

### Community 113 - "Front: stryker.config"
Cohesion: 0.11
Nodes (17): coverageAnalysis, disableTypeChecks, htmlReporter, fileName, inPlace, jsonReporter, fileName, mutate (+9 more)

### Community 115 - "Simulation.kt"
Cohesion: 0.22
Nodes (8): CostLine, CostSimulation, Estimate, Quote, RoutedMaterial, StageCost, StageRate, priceDividesDirectCostPlusFeeByWhatTheChannelLeaves()

### Community 116 - "Testes: CostRulesTest"
Cohesion: 0.35
Nodes (9): CostFields, InternalEstimate, hiddenFieldsLeaveOnlyTheRecipe(), inputsAreChecked(), internalEstimateKeepsTheTrimmedSourceAndOnlyAcceptsTheSameRepetition(), invalid(), legacyAccountsSeeEveryFieldAndManagedOnesOnlyTheirGrants(), quote() (+1 more)

### Community 118 - "Acesso: AdministrationQuery"
Cohesion: 0.16
Nodes (3): AdministrationQuery, AuditPage, DirectoryView

### Community 120 - "Front: shift.spec"
Cohesion: 0.15
Nodes (8): json(), measure(), Movement, Operation, Order, reconcile(), Report, root

### Community 121 - "Terceirização: OutsourcingService"
Cohesion: 0.20
Nodes (10): LotDispatched, LotReturned, LotSupplemented, PendingLot, PendingServices, ServiceGroup, DispatchOrder, DispatchPiece (+2 more)

### Community 123 - "restore_test_database.py"
Cohesion: 0.39
Nodes (4): restore(), count(), run(), sql()

### Community 124 - "DomainError"
Cohesion: 0.07
Nodes (10): Conflict, DomainError, Forbidden, Invalid, NotFound, Unavailable, AccessSchemaTest, AuditTrailTest (+2 more)

### Community 125 - "CI: verify (2)"
Cohesion: 0.12
Nodes (16): name, runs-on, name, runs-on, name, runs-on, name, runs-on (+8 more)

### Community 127 - "Glossário"
Cohesion: 0.06
Nodes (44): Perfil de acesso (access_profile), access.domain.Authority, access.api.Authorizer, ADR 0003 Modelo de autorização, Conta legada vs gerenciada, Chaves tipadas (Permission, AuditAction, Capability, ProtectedField), RecordScope, @ScopedProjection (+36 more)

### Community 128 - "Docs: plano-fundacao-acesso-engenharia"
Cohesion: 0.10
Nodes (27): Eventos de domínio AFTER_COMMIT (PlantChangeRelay), Plano de fundação, acesso por setor e engenharia de produto, Administração de pessoas e equipes (aprovada 01/12/2026), Cadastros: categoria, unidade, matéria-prima, produto, peça, Consulta de equipe por setor (GET /api/sectors/{sectorId}/team), Ficha de composição e roteiro por peça versionados (V1/V2 imutáveis), Provas de F2 (bloqueio de arquitetura e cobertura), Scripts setup/up/verify/down.ps1 (+19 more)

### Community 129 - "advisories.py"
Cohesion: 0.47
Nodes (3): fetch(), inspect(), severity()

### Community 130 - "AGENTS.md — Trabalho no ERP Industrial"
Cohesion: 0.07
Nodes (32): AGENTS.md — Trabalho no ERP Industrial, EngineeringTest, ADR 0001 Leitura por SQL direto, Authorizer, production.api.BoardFinances, BoundariesTest.contextsHaveNoCycles, ADR 0002 SPI na api do consumidor, production.api.ExternalKitBacklog (+24 more)

### Community 133 - "Docs: comparacao"
Cohesion: 0.20
Nodes (14): Registrar apontamento (kits produzidos, perda, pausa), ERP Fábrica - comparação de estudos de interface (3 direções x 4 telas), Etapas do roteiro: Pendente, Corte, Pintura, Serviço externo, Montagem, Concluído, Domínio: fábrica de brinquedos em MDF (kits de montar), Ficha técnica / BOM versionada (Vila Natalina v3), Potencial de montagem (kits possíveis com peças disponíveis), Reserva de materiais (reserva inicial, consumidas, saldo), Dashboard (industrial / do turno / visão gerencial) (+6 more)

### Community 134 - "Docs: montagem-detalhe-anotado"
Cohesion: 0.20
Nodes (14): Anotação vermelha: desalinhamento das colunas Reservadas/Livres, Base de madeira (12 físicas, 1 por kit), Breadcrumb Produção / Montagem, Card capacidade restante (Se separar 1 kit agora: 4 kits), Casinha branca (14 físicas, 2 por kit), Coluna Livres (antes → depois), Coluna Reservadas (antes → depois), Selo Dados de exemplo (+6 more)

### Community 135 - "Engenharia: cutting"
Cohesion: 0.29
Nodes (7): cutFields, PieceRouteFields(), insertStep(), RouteEditor(), Piece, standardSteps, withSteps()

### Community 138 - "CI: verify (3)"
Cohesion: 0.15
Nodes (12): permissions, permissions, name, permissions, contents, pull-requests, types, branches (+4 more)

### Community 139 - "CI: verify (4)"
Cohesion: 0.15
Nodes (13): with, cache, cache-dependency-path, compression-level, distribution, fetch-depth, if-no-files-found, java-version (+5 more)

### Community 141 - "Custos: JdbcSalesChannels"
Cohesion: 0.19
Nodes (3): amount(), JdbcSalesChannels, ChannelTerms

### Community 151 - "FoundationRulesTest.kt"
Cohesion: 0.09
Nodes (3): JdbcItemPhotoRepository, PhotoContent, FoundationRulesTest

### Community 155 - "Front: tsconfig"
Cohesion: 0.18
Nodes (10): compilerOptions, jsx, lib, module, moduleResolution, noEmit, skipLibCheck, strict (+2 more)

### Community 156 - "CI: verify (5)"
Cohesion: 0.18
Nodes (11): name, needs, runs-on, strategy, check, evidence, stage, e2e (+3 more)

### Community 159 - "PermissionRulesTest.kt"
Cohesion: 0.15
Nodes (7): Sector, Decision, ALLOW, DENY, EffectiveModule, AuthorityTest, PermissionRulesTest

### Community 161 - "Front: package"
Cohesion: 0.20
Nodes (10): scripts, api:types, build, dev, e2e, format, lint, mutation (+2 more)

### Community 162 - "Testes: PermissionKeysTest"
Cohesion: 0.16
Nodes (3): check_order_pdf(), compact(), PermissionKeysTest

### Community 164 - "Testes: KernelValuesTest"
Cohesion: 0.26
Nodes (3): amount(), DecimalText, KernelValuesTest

### Community 165 - "Projeto: compose"
Cohesion: 0.22
Nodes (8): command, image, volumes, services, identity, volumes, mariadb-data, scoped-realm-data

### Community 166 - "Docs: fluxo-entrada-grupo-unidade"
Cohesion: 0.31
Nodes (9): Tela de trabalho mostra Grupo e Unidade no topo, Decisão: a quantas fábricas a pessoa tem acesso?, Diagrama: Como a pessoa entra no ERP (grupo e unidade), Login com usuário e senha, Mundo Eduk (grupo) / Fábrica do Mundo Eduk (unidade), Sem fábrica liberada: orientação para pedir acesso ao administrador, Ação Trocar unidade (só para quem tem várias fábricas), Uma fábrica: entra direto na unidade (+1 more)

### Community 167 - "Docs: terceiros-detalhe"
Cohesion: 0.31
Nodes (9): Entregas recebidas (entregas parciais por lote), Resumo KPIs: Solicitações, Planejado, Entregue, A entregar (kits), Painel de detalhe do lote (oficina, serviço, preço por kit), Lista de lotes (master) - Lote 104/105/103 por produto, Oficina terceirizada (ex.: Oficina Ipê), Regra: pagamento aguarda a conclusão do lote, Tela Serviços de terceiros (Produção externa) - detalhe do lote, Botão Simular entrega dos restantes (+1 more)

### Community 168 - "CI: verify (6)"
Cohesion: 0.22
Nodes (9): group, queue, concurrency, environment, if, name, needs, runs-on (+1 more)

### Community 171 - "Projeto: compose (2)"
Cohesion: 0.25
Nodes (8): environment, DB_PASSWORD, DB_URL, DB_USER, ERP_DIRECTORY_BASE, OIDC_ISSUER, OIDC_JWKS, SPRING_FLYWAY_LOCATIONS

### Community 172 - "Projeto: compose (3)"
Cohesion: 0.25
Nodes (8): ERP_DEMO_ADMIN_PASSWORD, ERP_DIRECTORY_ENABLED, ERP_DIRECTORY_SECRET, JAVA_OPTS_KC_HEAP, KC_HOSTNAME, KC_HTTP_RELATIVE_PATH, WEB_ORIGIN, environment

### Community 173 - "Docs: 0001-leitura-por-sql-direto"
Cohesion: 0.25
Nodes (7): BoundariesTest.sqlStaysInPersistenceAdapters, ExecutionService, JdbcDashboard, JdbcEngineering, JdbcStageReports, StageReportEntry, TableOwnershipTest.onlyTheOwnerQueriesItsTables

### Community 174 - "Docs: 0010-toda-acao-e-atomica"
Cohesion: 0.25
Nodes (7): AdministrationGate.lockedGroup, CatalogRepository.lock, PlantLock.lock, ProductionOrders.lock, PublicationTest.publicationsOfTheSameGroupNeverRunTogether, SheetRepository.lockCatalog, Administração de usuários (AdministrationGate)

### Community 177 - "Projeto: compose (4)"
Cohesion: 0.29
Nodes (7): command, depends_on, image, volumes, condition, db, api

### Community 180 - "CI: verify (7)"
Cohesion: 0.29
Nodes (7): BASE, DEFAULT_BRANCH, ERP_ARTIFACT_ID, ERP_RELEASE_PROOF_KEY, GH_TOKEN, PR_NUMBER, env

### Community 181 - "CI: verify (8)"
Cohesion: 0.29
Nodes (7): merged-release, if, name, needs, outputs, runs-on, merged

### Community 183 - "onboard_tenant.py"
Cohesion: 0.10
Nodes (14): check_directory(), DirectoryCheckError, NoRedirect, _service_url(), write_private(), apply_sql(), database_rows(), ensure_admin() (+6 more)

### Community 184 - "Projeto: compose (5)"
Cohesion: 0.33
Nodes (6): environment, MARIADB_DATABASE, MARIADB_PASSWORD, MARIADB_RANDOM_ROOT_PASSWORD, MARIADB_ROOT_HOST, MARIADB_USER

### Community 185 - "Projeto: compose (6)"
Cohesion: 0.33
Nodes (6): healthcheck, interval, retries, start_period, test, timeout

### Community 188 - "Docs: galeria"
Cohesion: 0.33
Nodes (5): Alternativa C · Caderno de gestão, Alternativa A · Central de produção, Galeria: três alternativas de interface, Alternativa B · Estação de turno, Frontend index.html (Estação de turno)

### Community 189 - "Front: package (2)"
Cohesion: 0.33
Nodes (6): dependencies, keycloak-js@26.2.0, react@19.2.4, react-dom@19.2.4, keycloak-js, react-dom

### Community 190 - "Front: .prettierrc"
Cohesion: 0.33
Nodes (5): endOfLine, printWidth, semi, singleQuote, trailingComma

### Community 191 - "Núcleo: schema.d"
Cohesion: 0.33
Nodes (5): components, $defs, operations, paths, webhooks

### Community 192 - "Front: tsconfig.test"
Cohesion: 0.33
Nodes (5): compilerOptions, types, extends, include, ./tsconfig.json

### Community 193 - "CI: verify (9)"
Cohesion: 0.33
Nodes (6): sonar, id-token, name, needs, permissions, runs-on

### Community 194 - "Projeto: compose (7)"
Cohesion: 0.40
Nodes (5): command, image, ports, volumes, db

### Community 195 - "Projeto: compose (8)"
Cohesion: 0.40
Nodes (5): web, depends_on, image, ports, volumes

### Community 200 - "CI: verify (10)"
Cohesion: 0.40
Nodes (5): verify, if, name, needs, runs-on

### Community 201 - "Infra: corte"
Cohesion: 0.40
Nodes (5): Cabeçote (ferramenta de corte), Ilustração isométrica de mesa de corte CNC (corte.png), Mesa de corte CNC (pórtico), Peças recortadas na chapa (contornos/nesting), Tema de login 'estacao' (Keycloak)

### Community 203 - "Engenharia: ItemPhotoField"
Cohesion: 0.67
Nodes (4): ItemPhotoField(), choose(), report(), photoError()

### Community 204 - "CI: verify (11)"
Cohesion: 0.50
Nodes (4): name, needs, runs-on, coverage

### Community 205 - "CI: verify (12)"
Cohesion: 0.50
Nodes (4): name, needs, runs-on, integration

### Community 207 - "Projeto: ficha-canais-de-venda"
Cohesion: 0.67
Nodes (3): Prévia de importação de pedido do Mercado Livre (vínculo por SKU), open() navegação de páginas, Rascunho de venda (demonstração)

## Ambiguous Edges - Review These
- `Impressão da OS (PDF com assinatura por linha)` → `PDF requirements (pypdf)`  [AMBIGUOUS]
  scripts/pdf-requirements.txt · relation: conceptually_related_to

## Knowledge Gaps
- **314 isolated node(s):** `./tsconfig.json`, `ADMINISTRATION`, `COSTS`, `DASHBOARD`, `ENGINEERING` (+309 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 1227 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **53 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `Transferir instalação para MariaDB` connect `Migração de banco (script)` to `Deploy e operação (docs)`, `Projeto: README`?**
  _High betweenness centrality (0.336) - this node is a cross-community bridge._
- **What connects `./tsconfig.json`, `ADMINISTRATION`, `COSTS` to the rest of the system?**
  _314 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Políticas de pessoas e estoque JDBC` be split into smaller, more focused modules?**
  _Cohesion score 0.017197020988490182 - nodes in this community are weakly interconnected._
- **Why does `Índice de documentação` connect `Projeto: README` to `Docs: plano-fundacao-acesso-engenharia`, `AGENTS.md — Trabalho no ERP Industrial`, `Docs: versoes`, `Aderência à lista do cliente — ERP Fábrica`, `Docs: plano-paridade-industrial`, `Docs: plano-arquitetura-alvo`, `Deploy e operação (docs)`, `Glossário`, `Migração de banco (script)`?**
  _High betweenness centrality (0.333) - this node is a cross-community bridge._
- **Should `Casca do app (front)` be split into smaller, more focused modules?**
  _Cohesion score 0.022142233856893543 - nodes in this community are weakly interconnected._
- **Why does `Conferência de Engenharia e Produção com o Excel` connect `Aderência à lista do cliente — ERP Fábrica` to `Casca do app (front)`, `Docs: plano-paridade-industrial`?**
  _High betweenness centrality (0.276) - this node is a cross-community bridge._

### Low-confidence Hints
_AMBIGUOUS edges — the extractor was unsure. Verify before acting on these._

- **What is the exact relationship between `Impressão da OS (PDF com assinatura por linha)` and `PDF requirements (pypdf)`?**
  _Edge tagged AMBIGUOUS (relation: conceptually_related_to) - confidence is low._