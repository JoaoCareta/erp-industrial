# Glossário

Termos da fábrica (interface, em português) e o nome usado no código (em inglês). Um termo novo entra aqui no mesmo PR que o introduz.

| Interface | Código | Contexto dono | Observação |
|---|---|---|---|
| Fábrica (unidade) | `plant`, `PlantId` | Access | O código usa `plant`. A rota pública mantém `/api/units/{plant}`, e o segmento `units` só muda em um PR de contrato. |
| Grupo | `group`, `GroupId` | Access | O catálogo de engenharia é do grupo e vale para todas as suas fábricas. |
| Cliente (empresa) | `tenant`, `TenantRealm`, `TenantLogin` | Access | Um grupo com o próprio emissor de login (realm), endereço (`web_host`) e cliente do diretório. A tela diz "Empresa"; o Keycloak diz "realm"; o código diz `tenant` e o identifica pelo `GroupId`. Suspenso, perde o login na hora ([ADR 0009](adr/0009-login-por-cliente.md)). |
| Instalação original | `OwnInstallation` | Access | O cliente que já existia antes do login por cliente: emissor e chaves vêm de `OIDC_ISSUER` e `OIDC_JWKS`, e o diretório usa `ERP_DIRECTORY_SECRET`. |
| Registro removido | `removed_record` | Access | Ficha completa (membros, direitos, regras) de conta, equipe ou perfil removidos, guardada só para inclusão. |
| Lançamento só de inclusão | gatilhos `*_append_only_*` | Todos | Lançamentos, conferências, vendas e o histórico de acesso não se apagam nem se reescrevem; a correção é um estorno. |
| Ação concedida | `action` (`Actions`) | Access | Os nomes coincidem com a tabela `action`, por exemplo `stock.read`. |
| Ficha técnica / versão publicada | `Sheet`, `publication` | Engineering | A OS copia a versão publicada no momento da criação. Publicar trava o catálogo do grupo (`catalog_lock`) antes de ler: publicações do mesmo grupo nunca correm juntas. |
| Rascunho da ficha / Excluir rascunho | `Draft`, `SheetService.openDraft`/`removeDraft`, `Draft.requireChangeable` | Engineering | Composição gravada antes de publicar. Volta à tela ao escolher o produto (o rascunho em aberto mais recente) e pode ser excluída na revisão vista; o rascunho já publicado fica, porque a versão o referencia. |
| Excluir cadastro | `CatalogService.remove`, `CatalogRules.requireRemovable`/`requireDeleted`, `AuditedOperation.CATALOG_REMOVE` | Engineering | Só o administrador do grupo (`engineering.edit` e `admin.open` em todas as unidades) exclui, e só o cadastro que nada usa: citado numa ficha (rascunho ou versão) ou apontado por estoque, OS, venda, preço ou outro cadastro, ele fica e é desativado (Ativo). Trava o catálogo do grupo, como a publicação, e vai para o histórico de acessos. |
| Recarregar a tela | `useUnsavedEdits`, `UnsavedDialog` (front, `app/ReloadGuard.tsx`) | Front | Clicar no item do menu da tela aberta a remonta e relê; em outro item, troca de tela. Formulário com algo digitado depois do último envio faz a tela perguntar antes nos dois casos; formulário fechado não conta. |
| Ordem de serviço (OS) | `ProductionOrder`, `OrderView` | Production | Estados: `draft`, `released`, `closed`. |
| Apontamento de etapa | `StageReport` | Production | |
| Perda na etapa | `StageCommand.lost`, `StageReport.lost` | Production | Sai do saldo da etapa e não segue para a próxima. Um apontamento pode ter só perda. |
| Histórico de apontamentos | `StageReportEntry`, `HISTORY_LIMIT` | Production | Os últimos 500 apontamentos da fábrica, com OS, peça, etapa e quem apontou. |
| Conferência de kits | `KitReceipt`, `KitRecount`; casos de uso `ReceiptService` (a de intermediário em `IntermediateReceipts`) e `RecountService` | Production | |
| Intermediário | `OrderOutput`, `InternalReceipt` | Production / Stock | Material fabricado internamente, usado por outra OS. |
| Movimentação / estorno | `Movement`, `Posting.Reversal` | Stock | |
| Reserva | `Reservation` | Stock | |
| Separação para montagem | `Separation` | Stock / Planning | |
| Movimento manual de peças (inventário, reserva, perda, estorno) | `PartMove`, `PartLedger`, `PartMoveService` | Planning | O saldo vem de `PartPlanning.balances`; o movimento serializa pela conta da peça. |
| Remessa a terceiro / lote | `ExternalLot`, `Shipment` | Outsourcing | O contrato é por `piece` ou por `kit`. |
| Devolução, perda, complemento | `Delivery`, `Supplement` | Outsourcing | |
| Venda, expedição, devolução | `Sale`, `SaleDispatch`, `ReturnRecord` | Sales | |
| Compra | `Purchase`, `PurchaseOrder` | Purchasing | |
| Estimativa e custo final da OS de intermediário | `InternalCost` | Costs | |
| Simulação de preço | `CostSimulation`, `Quote` | Costs | |
| Eventos do turno | `ShiftEvent` (visão `shift_event`) | Dashboard | Reúne `production_shift_event`, `sales_shift_event` e `purchasing_shift_event`, publicadas pelos donos dos dados. |
| Fato de negócio | `PlantEvent`, um por comando que muda a fábrica: `OrderCreated`, `OrderReleased`, `StageReported`, `OrderClosed`, `KitsReceived`, `ReceiptRecounted`, `RecountResolved`, `KitsSeparated`, `SeparationCancelled`, `PartMoved`, `LotDispatched`, `LotReturned`, `LotSupplemented`, `MaterialPosted`, `OpeningCostChanged`, `PurchaseRecorded`, `PurchaseReversed`, `KitStockOpened`, `KitStockCorrected`, `SaleConfirmed`, `SaleDispatched`, `SaleCancelled`, `SaleReturned`, `ChannelChanged`, `ListingChanged`, `BasePriceChanged`, `StageRatesChanged`, `InternalCostEstimated`, `AdministrationChanged` | Contexto que causa o fato (na sua `api`) | Publicado depois da gravação; uma repetição idempotente não publica. O `FactDiscipline` confere as duas coisas em todo caso de uso que os testes de integração exercitam. O Painel escuta `PlantEvent` depois do commit. Não há evento genérico de "algo mudou". |
| Visão publicada | `account_display`, `item_label`, `order_label`, `stock_reversal`, `*_shift_event`, `*_management_posting` | Dono dos dados | O que um contexto oferece ao banco dos outros. Uma visão alheia lê só estas, nunca as tabelas do dono (`TableOwnershipTest`). |
| Valor e quantidade | `Money` (reais com centavos) e `Quantity` (decimal exato), em `shared.kernel` | Núcleo | Iguais pelo valor, não pela escala. No JSON saem como texto (`ValueJson`), para o navegador não perder precisão. Compras e vendas os usam no domínio. |
| Enum com chave | `Keyed` e `keyed<E>(texto)` em `shared.kernel`; entradas em maiúsculas (`OrderStatus.RELEASED`) com a chave em minúsculas (`"released"`) | Núcleo | A chave é o `toString` e o texto que trafega no JSON (`ValueJson.keyedEnums`), nas rotas (o controlador recebe o texto e chama o `parse` do enum) e nas colunas (`.key` ao gravar, `stored<E>(texto)` ao ler: chave desconhecida no banco é falha, não erro de validação). Nunca use `.name` de um enum numa borda. |
| Contrato de porta | `PortContractTest` | Provedor da porta | Fixa, contra o provedor real, o que o consumidor de uma porta `*.api` espera: vazio, zero ou nulo para dado ausente e o tipo de erro. Mudar uma dessas respostas exige mudar o consumidor. |
| Mutação do domínio | Pitest (`erp.*.domain`, núcleo) e Stryker (`src/*/domain`), workflow `mutation.yml` | Testes unitários | Mede se os testes matam mudanças nas regras; piso de 90% (ADR 0007). Teste sem Spring precisa de `@Tag("unit")` para entrar na conta (`BoundariesTest`). |
| Conta gerenciada (perfil, equipes e regras pessoais) | `Authority`, `managed` | Access | Conta com `user_policy` na fábrica; sem ela, vale a concessão legada (`effective_action`). |
| Escopo da ação (unidade ou setores) e campos protegidos | `RecordScope`, `<módulo>.data.<campo>` | Access | Handlers marcados com `@ScopedProjection` projetam linhas e campos; os demais exigem a unidade inteira. |
| Chave de permissão | `Permission` em `access.api`; `WorkAction` e `PermissionKey` no `docs/openapi.json` | Access | `<módulo>.<ação>` ou `<módulo>.data.<campo>`. O código cita sempre a constante; banco e tela guardam o texto, e `PermissionCatalog.canonical`/`legacy` traduzem os nomes antigos (`production.read`, `access.operations`). `PermissionKeysTest` confere os enums do contrato contra o catálogo. |
| Perfil de acesso | `AdminProfile`, `ProfileInput`, `access_profile` | Access | Conjunto nomeado de permissões. O alcance (`ProfileScope`) é a unidade inteira ou os setores das equipes da pessoa. |
| Setor que é etapa da produção | `Sector.productionStep`, `PlantSector.productionStep`, `sector.production_step` | Access | Setor marcado como "Não é uma etapa da produção" (administrativo, comercial) não aparece entre as etapas do roteiro da Engenharia (`GET /route-steps`). |
| Tipo de acesso (Personalizado ou Administrador) | `administrator` | Access | Antes chamado "Perfil de acesso" na tela. |
| Administração de usuários, equipes e perfis | `PersonAdministrationService` (com a conta e o login em `PersonIdentity`), `TeamAdministrationService`, `ProfileAdministrationService`; a tela lê por `AdministrationQuery` | Access | Toda escrita passa pelo `AdministrationGate`: bloqueia o grupo e exige administrador. O comando termina em `gate.done`, que audita a ação e publica `AdministrationChanged` juntos, depois de gravar; `BoundariesTest.administrationCommandsCloseThroughTheGate` falha se um comando não chegar nele. |
| Canal de venda e preço de referência | `SalesChannel`, `ChannelSettings` | Costs | A venda congela o canal e o preço de referência na confirmação. |
| Preço de venda base | `BasePrice`, `product_base_price` | Costs | Um por produto na fábrica. Vale como preço de referência nos canais sem referência própria e preenche o preço unitário em Vendas. |
| Condições de venda do canal | `SaleTerms`, `SaleChannelTerms` | Costs / Sales | Preço sugerido e taxas de cada canal habilitado, mostrados no registro da venda com o líquido por unidade. |
| R$/hora da etapa | `StageRates`, `cost_stage_rate` | Costs | Configuração da gestão (`costs.write`), gravada por nome da etapa com "Salvar R$/hora"; calcular o custo nunca grava. Volta preenchido em qualquer produto com a mesma etapa. |
| Custo do inventário inicial | `OpeningCost`, `OpeningCosts`, `stock_account.opening_cost` | Stock | Reais por unidade do material, informados no Estoque pelo administrador; quem vê `stock.data.costs` só consulta. A simulação de Custos usa este valor enquanto o material não tiver compra; com compra, vale o preço das compras. |
| Foto do item | `PhotoContent`, `item_photo` | Engineering | PNG ou JPEG, até 512 KiB. |
| Subproduto | `isSubproduct` | Engineering | Só materiais. |
| Módulo | projeto do Gradle (`erp/<contexto>`, `platform/<nome>`); pacote do npm (`frontend/packages/<contexto>`, `@erp/<contexto>`) | Todos | Um contexto tem o módulo de implementação e o contrato `-api`; a base comum e o acesso ficam em `platform/` ([ADR 0012](adr/0012-modulos-por-contexto.md)). |
| Contrato `-api` | `erp/<contexto>-api`, pacote `erp.<contexto>.api` | Todos | Fatos, portas e tipos que outros contextos usam. Outro contexto só chega pelo `-api`, sem Spring; o `ModuleGraphTest` confere. |
| Retrato | `system-portrait.txt`, `http-portrait.txt`, `ui-portrait.json` | Todos | Foto do que o sistema expõe (beans e classes, respostas HTTP por perfil, telas por perfil). Mudança no retrato é revisada no PR. |
| Mapa de comportamento | `docs/comportamento/*.md`, `scripts/behavior_map.py` | Todos | Cada tela, botão, rota e permissão, com o teste que a prova. Linha sem teste ou teste que não roda reprova o Fast. |
