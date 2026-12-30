# Plano de implementação do ERP após a PR #5

**Objetivo do primeiro marco.** Uma pessoa autorizada imprime a OS, confere uma entrega parcial, registra uma venda de demonstração, corrige uma contagem e encerra a ordem. Outra pessoa consegue explicar cada saldo pelos movimentos registrados. Desenvolvimento pode executar as etapas abaixo com dados sintéticos. Os parâmetros reais da fábrica ficam para a entrada em operação.

## Ponto de partida em 27/11/2026

Na base integrada `583b11d`, Engenharia publica fichas versionadas, Produção fixa a versão na OS e Estoque controla reserva e consumo. A conferência parcial já dá entrada nos kits.

**Regras confirmadas pelo interlocutor em 27/11.** A administração configura a autonomia por ação e escopo. Um líder pode liberar OS se tiver a concessão. O administrador tem acesso completo no seu escopo. A conferência física dá entrada nos acabados. Uma correção preserva o histórico e informa a divergência. Encerrar a OS libera a parte ainda reservada da matéria-prima. A taxa horária varia por etapa. [Registro das decisões](aderencia-requisitos-industriais.md)

## Primeiro marco — execução da OS e saldos

| Ordem | O que implementar | Teste que encerra a entrega |
|---|---|---|
| 1. Impressão da OS e planejamento laser (abas 2, 6 e 14) | Finalizar a impressão a partir da composição congelada na OS, com número, versão, peças, lote, materiais e etapas. Em Engenharia, simular o lote na versão selecionada. Indicar peças com dados de corte incompletos. Os dois recursos podem ser revisados separadamente. | Publicar V2, imprimir uma OS de V1 em PDF e conferir conteúdo e paginação. Simular 150 kits com duas peças cada, capacidade de 98 por corte e 57 minutos por corte. Esperar 4 cortes e 228 minutos. |
| 2. Acabados e venda do piloto (abas 10 e 11) | Concluir o saldo por fábrica e produto. Integrar inventário inicial, conferência e venda à interface. Registrar data, canal, quantidade, preço e total. Exibir histórico e saldo na OS e em Vendas. No piloto, a confirmação explícita da venda efetiva a baixa. | Migrar uma base com entradas anteriores e conferir o mesmo saldo. Receber 30, vender 10, reenviar a venda e receber mais 70 resulta em 90 kits. Duas vendas concorrentes da última unidade produzem uma única baixa. |
| 3. Correção da conferência | Criar ajuste vinculado à entrada original e fila de divergências por unidade. Exibir contagem anterior, recontagem, impacto no saldo e motivo. A API valida a permissão e a revisão da conferência. Estoque e Produção confirmam juntos o efeito do ajuste. | Executar os dois exemplos da seção de correção abaixo, incluindo reenvio e venda simultânea. Fechar a divergência uma única vez e rastrear o movimento usado para conciliá-la. |
| 4. Encerramento antecipado | Na OS liberada, mostrar kits conferidos, quantidade que deixou de ser produzida e reserva restante por material. Ao confirmar, registrar responsável, data e liberação no extrato. Bloquear novos consumos e conferências ordinárias na OS encerrada. Preservar acesso ao histórico e às divergências. | De 30 placas reservadas e 12 consumidas, liberar 18. O físico permanece igual, o disponível sobe 18 e a reserva da OS zera. Repetir o encerramento e disputar com um apontamento preserva a conciliação. |

**Acesso acompanha cada entrega.** Reutilizar as verificações de ação por unidade no servidor e na interface. Incluir no plano de Acesso a tela administrativa para atribuir e revogar as novas ações no cadastro. Demonstrar com duas contas de líder na mesma unidade, concedendo liberação a uma delas. Revogar a permissão e repetir a operação na sessão aberta. Testar correção e encerramento separadamente.

## Correção da conferência

Fluxo acordado em 27/11 para uma OS aberta de 150 kits. Usar como base a quantidade líquida já conferida, incluindo ajustes anteriores. Cada correção registra autor, data, motivo e referência à conferência.

| Recontagem de 30 para 28 | Resultado esperado |
|---|---|
| Já foram vendidos 10 kits | O saldo disponível passa de 20 para 18. O histórico conserva a venda de 10 e a conferência de 30, acrescida do ajuste de −2. A OS passa a mostrar 28 conferidos líquidos e 122 por conferir. |
| Já foram vendidos 28 kits | O ajuste consome as duas unidades disponíveis. O saldo final é zero e a conferência fica corrigida. |
| Já foram vendidos 29 kits | Falta uma unidade para conciliar. Abrir divergência e proteger a unidade ainda em saldo contra nova venda. Uma pessoa autorizada verifica contagem, expedições e entradas. Após regularização documentada, revalidar e aplicar o ajuste uma única vez. |

## Entregas que podem avançar com os dados disponíveis

| Ordem | Implementação e dependência | Exemplo de aceite técnico |
|---|---|---|
| 5. Compras (abas 3, 7 e 9) | Registrar material, unidade, fornecedor, data, quantidade e valor. Gravar compra e entrada no mesmo lançamento, com estorno vinculado. Filtrar material, fornecedor e período. Exibir último preço e custo médio ponderado. Esta frente pode começar junto da etapa 1. | Dez placas por R$ 100 e dez por R$ 140 somam 20 placas e R$ 240. Exibir último preço de R$ 14 e média de R$ 12. Estornar a segunda compra reconcilia quantidade e valor. |
| 6. Terceirização (aba 8) | Vincular remessa à OS, peça e terceiro. Registrar data e quantidade de cada retorno e mostrar saldo em poder do terceiro. Manter o histórico e separar retorno físico, perda declarada e custo do serviço. | Enviar 100 e receber 60 deixa 40 pendentes. Reenviar o registro do retorno mantém as mesmas 40. Um segundo retorno de 40 encerra o saldo físico. |
| 7. Capacidade e reposição (abas 5, 9 e 13) | Identificar peças pela versão da ficha. Registrar movimentos por peça e unidade, incluindo montagem, reserva e perda. Simular capacidade com o menor quociente inteiro entre peças livres e peças exigidas. Para reposição, mostrar consumo por período selecionado, físico, reservado e disponível. | De 40 peças prontas, 30 já usadas e duas por kit, restam cinco montagens se os demais componentes bastarem. Se um componente obrigatório zera, a capacidade cai a zero. Testar o alerta com período, saldo e limite explícitos na simulação. |
| 8. Custos e preços por canal (abas 3, 12 e 15) | Usar a versão da ficha, os preços de compra e os tempos por etapa. Permitir simulações com método de valorização, taxas, impostos, comissão e margem informados. Exibir a memória de cálculo por material e etapa. | Seis minutos de corte a R$ 60/h e três de pintura a R$ 40/h somam R$ 8 de trabalho. Com R$ 12 de material, o custo direto é R$ 20. Em um ensaio por canal, custo de R$ 60 e deduções de 40% sobre o preço resultam em R$ 100. |
| 9. Painel do turno (aba 1) | Começar com ordens, apontamentos e kits conferidos. Acrescentar vendas, compras e capacidade quando cada origem estiver validada. Filtrar por unidade e período e permitir abrir os registros que compõem cada total. | Reconciliar os números do painel com OS, Kanban e extratos após a venda, correção e encerramento do primeiro marco. Testar troca de unidade e acesso parcial. |

## Homologação antes do uso real

### Decisões e exemplos de aceite de 28/11/2026

As respostas do cliente por áudio e texto e as decisões do solicitante neste chat orientam a próxima revisão do piloto. A coluna de origem identifica quem definiu cada regra. Os registros de 27/11 abaixo descrevem o comportamento entregue naquela data.

Na revisão dos protótipos, o solicitante escolheu **Detalhe (layout 3)** tanto para Serviços de terceiros quanto para Estoque de montagem. Pediu consistência visual e alinhamento das colunas de reserva e saldo livre. [Plano de implementação e referências visuais](plano-regras-e-paineis-industriais.md)

| Área responsável | Origem da decisão | Regra e exemplo de aceite |
|---|---|---|
| Comercial / Estoque | Solicitante, item 1. Cliente, áudio das 13h43 sobre devoluções. | Confirmar um pedido de 10 kits exibe 30 físicos, 10 reservados à venda e 20 disponíveis. Expedir os 10 deixa 20 físicos, zero reservados e 20 disponíveis. Se o pedido for cancelado antes da expedição, os 30 ficam disponíveis imediatamente. Após a expedição, a devolução exige recebimento e conferência das condições dos kits para disponibilizar os aproveitáveis e registrar as perdas. |
| Compras / Engenharia | Cliente, resposta escrita à pergunta 2, imagem e áudio das 13h44. | A ficha deve usar o custo médio ponderado. Duas compras de dez placas por R$ 100 e R$ 140 totalizam R$ 240. Cada placa custa R$ 12 e meia placa custa R$ 6. O cliente aceita PEPS se a média for inviável. |
| Estoque / Compras | Cliente, áudio das 13h46. Solicitante, item 3 e aprovações posteriores do aviso imediato e da janela de 168 horas. | A referência é o consumo real de cada material na fábrica nas **168 horas anteriores ao instante da avaliação**. Compras recebe um resumo semanal e vê o aviso assim que o saldo livre fica insuficiente. Com 50 placas físicas, 30 reservadas e 25 consumidas nessa janela, as 20 livres justificam o alerta. A reserva reduz o disponível e o consumo entra no histórico na baixa efetiva. As compras costumam ocorrer a cada 15 dias. |
| Produção externa | Cliente, áudio das 13h48 sobre a entrega integral. Solicitante, item 4 sobre o pagamento. | O retorno parcial atualiza a quantidade pendente. Com 95 de 100 kits devolvidos, faltam cinco e o pagamento aguarda. A fábrica repõe a peça faltante para o terceiro completar a montagem. Ao entregar os 100 a R$ 2 cada, o lote é concluído e o valor integral do serviço fica liberado para pagamento no Financeiro. |
| Produção / Estoque | Cliente, áudio das 13h49 sobre a destinação. Solicitante, item 5 sobre a separação. | A casinha entra no saldo de montagem quando é destinada à montagem. A separação para um kit retira duas casinhas do saldo livre e as vincula àquela ordem. De dez livres, sobram oito para até quatro outros kits, se os demais componentes bastarem. A conferência do kit preserva esse saldo. |

**Cadastro dos tempos por produto.** Na resposta ao item 6, repassada em 30/11/2026, o cliente confirmou que vai preencher os tempos diretamente no ERP, um produto por vez. Em Engenharia, seleciona o produto e informa os minutos por kit em cada etapa da peça. Por exemplo, pode registrar 6 minutos de corte e 3 de pintura, publicar a ficha e passar ao próximo produto. Quando a peça tem rendimento e minutos por corte, a ficha calcula o tempo de corte por kit.

**Homologação de custos e preços.** Gestão usa os tempos da ficha publicada e informa a taxa de cada etapa em **Custos e preços**. Para conferir o preço de venda, continua pendente o exemplo de um canal com custo do produto, comissão, imposto, margem desejada e preço final esperado pelo Comercial.

**Configuração por canal.** Em 01/12/2026, o solicitante autorizou implementar a ficha com abas e corrigiu a posição do editor ao clicar em **Comissão**. O mesmo comportamento se aplica às demais linhas. O formulário abre imediatamente abaixo do campo acionado. Em **Permissões**, a ação **Configurar canais, taxas e preços de referência** permite à gestão gravar os parâmetros da unidade. O Comercial pode negociar o preço final de cada venda.

O canal guarda sua habilitação, a comissão, o percentual do meio de pagamento, o imposto estimado e a taxa fixa por unidade. O preço de referência e a exceção de taxa fixa pertencem ao par produto e canal naquela unidade. Zero indica uma cobrança configurada como gratuita. Um campo em branco deixa a estimativa pendente. O desconto pertence à venda em preparação.

No exemplo de aceite, uma unidade é vendida a R$ 53,00. Comissão de 10%, pagamento de 3%, imposto de 5% e taxa fixa de R$ 2,00 somam R$ 11,54. O cálculo aplica cada percentual ao preço final e arredonda sua parcela para centavos. Com custo de R$ 6,16, o resultado estimado é R$ 35,30. Os valores são ilustrativos. Cabe ao responsável comercial da unidade definir os valores reais.

**Complemento aprovado pelo solicitante em 28/11/2026.** Produção e Estoque dão entrada parcial do intermediário na conferência física das unidades aproveitáveis. O custo é provisório até o encerramento da OS. Na rodada do painel geral, a Gestão verá o valor das vendas na expedição e o valor liberado a terceiros na conclusão do lote. A consulta desses dois valores é restrita à Gestão na fábrica autorizada. O solicitante adiou o cadastro e a comparação de canais de venda. [Exemplos e critérios da rodada](plano-painel-geral-fabrica.md)

Na virada, reconciliar inventários e OS em aberto, ensaiar restauração e repetir a carga para identificar duplicações. Registrar data de corte, responsáveis pelos saldos e revisão aprovada.

## Critério de conclusão de cada entrega

Desenvolvimento começa pelo teste que demonstra o comportamento, verifica a versão resolvida no catálogo, preserva as fronteiras dos módulos e atualiza o OpenAPI quando a API mudar. Para lançamentos, testar autorização por unidade, reenvio após perda de resposta, concorrência, migração dos dados anteriores e reversão da transação em caso de falha. Conferir a jornada pela interface em português.

Em PowerShell 7, executar `./scripts/setup.ps1` e `./scripts/verify.ps1 -Base <SHA da base do PR>`. Para a branch atual, a base é `583b11d`. Exigir ao menos 90% de linhas e branches em cada módulo, com meta de 100%. Registrar comando, resultado, lacunas e próximo teste. O roteiro de regressão começa pela impressão da V1 e pelos quatro cortes no simulador. A jornada transacional continua com a venda de dez dos trinta kits conferidos.

### Onde cada etapa é testada no PR

| Etapas | O que a regressão confere | Testes executáveis |
|---|---|---|
| 1 · Impressão e laser | Depois de publicar a V2, reabrir a OS de 150 kits e ler o PDF da V1. Cada página identifica a OS e a versão. O documento traz quatro materiais e os doze roteiros completos. As onze peças de corte somam 34 cortes e 2.458 minutos. | [Jornada no Chromium](../frontend/e2e/production.spec.ts) e [conferência do PDF](../scripts/check_order_pdf.py) |
| 2–4 · Acabados, recontagem e encerramento | Reconciliar o saldo após venda e correção, limitar a devolução à expedição de origem e confrontar o extrato com o consumo quando o encerramento disputa a mesma reserva. | Testes transacionais [da OS](../erp/app/src/test/kotlin/erp/OrderClosureFlowTest.kt) e [de Vendas](../erp/app/src/test/kotlin/erp/SaleReturnFlowTest.kt) |
| 5 e 8 · Compras, custos e preços | Duas fichas publicadas usam quantidades e tempos diferentes. Compras de volumes desiguais, datas fora de ordem e o reenvio de um estorno conferem o custo médio, o último preço e a memória do custo de cada versão. | [Custos industriais](../erp/app/src/test/kotlin/erp/IndustrialCostingTest.kt) e [preços por canal](../erp/app/src/test/kotlin/erp/CostingFlowTest.kt) |
| 6–7 · Terceiros, capacidade e reposição | Duas oficinas e a montagem interna entregam na mesma OS. As entregas consomem as peças separadas uma vez. A reposição usa as baixas da fábrica que permanecem na janela de 168 horas. | [Montagem e saldos](../erp/app/src/test/kotlin/erp/OutsourcingKitFlowTest.kt), [extrato e janela móvel](../erp/app/src/test/kotlin/erp/StockLedgerRegressionTest.kt) e [jornada de terceiros](../frontend/e2e/outsourcing.spec.ts) |
| 9 · Painel do turno | Trocar de fábrica ou período com requisições pendentes preserva os dados da seleção atual. No Kanban, uma etapa cadastrada como `#finished` abre as peças disponíveis daquela etapa e a coluna de concluídas abre as peças finalizadas. | [Troca de contexto](../frontend/tests/dashboard-regressions.test.tsx) e [painel e Kanban no Chromium](../frontend/e2e/dashboard.spec.ts) |

A [matriz de aceite](../scripts/acceptance.py) exige resultados JUnit aprovados para essas regressões na verificação final de cada PR.

Em 28/11/2026, `./scripts/verify.ps1 -Base 583b11d` passou em banco descartável com os 127 cenários de aceite, 91 testes de interface, 16 jornadas em Chromium e os dois ensaios de carga e restauração. Nos 21 módulos, a menor cobertura de linhas foi 93,75% e a menor cobertura de branches foi 91,67%.

Em 30/11/2026, `./scripts/setup.ps1` passou. Em `./scripts/verify.ps1`, o teste de interface publicou duas fichas e recuperou os tempos de cada produto ao reabri-las. Os testes de custos e as 16 jornadas no Chromium também passaram. A verificação geral parou no ensaio de restauração, e `./scripts/verify.ps1 -Stage Operations` reproduziu a falha na validação do certificado HTTPS da API restaurada. Para retomar, conferir o emissor apresentado na conexão local e repetir esse ensaio. [Teste do cadastro por produto](../frontend/tests/ui.test.tsx)

## Entrega local do piloto

As nove etapas estão implementadas na branch `codex/paridade-industrial`. Em **Engenharia**, selecione o produto e a versão publicada para abrir **Planejamento laser**. Em **Ordens de produção**, abra a OS para imprimir a ficha congelada, conferir kits, corrigir a entrada ou encerrar a ordem. O extrato em **Estoque** identifica a OS que liberou a reserva.

**Vendas**, **Compras** e **Terceiros** mantêm o histórico dos lançamentos por unidade. **Planejamento** calcula a capacidade pela peça limitante e simula reposição. **Custos e preços** apresenta os componentes do custo e as deduções por canal. **Painel do turno** permite consultar a origem dos totais. **Permissões** controla as ações individuais na unidade selecionada.

Em 27/11/2026, a verificação sobre a base `583b11d` aprovou os 75 cenários de aceite obrigatórios, incluindo dez jornadas no Chromium. A suíte da interface passou em 63 testes. A cobertura superou o mínimo de 90% de linhas e branches por módulo e nas alterações mensuráveis. O PDF da OS V1 foi conferido em duas páginas após a publicação da V2. Evidências locais em `reports/acceptance.json`, `reports/coverage.json` e `reports/os-v1.pdf`.

O cadastro real dos responsáveis, a reconciliação dos saldos de abertura e a homologação dos parâmetros comerciais e industriais continuam sob responsabilidade das áreas identificadas acima.

[Plano mestre](plano-mestre.md) · [Histórico do piloto](plano-piloto-fabrica.md) · [Catálogo de versões](versoes.md) · [Contrato OpenAPI](openapi.json)

## Correções após a auditoria de 27/11/2026

O solicitante do projeto aprovou no chat da auditoria a paridade para os seis pontos abaixo. A taxa horária por etapa e a baixa de matéria-prima pelo consumo real continuam regidas pelas decisões de 27/11. As áreas indicadas são responsáveis pela conferência dos dados de operação.

| Área | Regra aplicada e exemplo reproduzível |
|---|---|
| Estoque / PCP | Na consulta padrão, o físico igual ou inferior ao consumo desde domingo aciona reposição, inclusive 0 contra 0 (aba 9, F:G). Período, limite e saldo disponível continuam acessíveis para simulações explícitas. Depois, no terceiro dia (T2-02), a simulação sem limite passou à regra do Resumo semanal (0 contra 0 não repõe); a comparação da aba 9 vale com o consumo digitado como limite. |
| Produção / Estoque | O painel e a reposição usam o calendário da fábrica em America/Sao_Paulo. Um apontamento em 02/11 às 01h UTC e seu consumo pertencem ao turno de 01/11 às 22h. Ambos os registros usam o mesmo instante. |
| Produção externa / Estoque | Na remessa, o ERP associa o material ativo de mesmo nome da peça dentro do grupo (aba 9, C). O vínculo fixa o identificador e a unidade. Dois materiais candidatos exigem resolver a ambiguidade. Cada retorno credita apenas as peças devolvidas, na transação da remessa. Devolver seis com saldo dez resulta em 16, inclusive após reenvio. |
| Engenharia / Estoque | Ficha e estoque compartilham a precisão de até seis casas decimais e 12 dígitos inteiros. Isso representa 0,13333 e 0,0164 da BOM. A ficha recusa 0,0000001 por kit. A criação da OS também valida o total do lote antes de gravá-lo. |
| Engenharia / PCP | Duas placas por corte (aba 2, G). Com 49 peças por placa, o rendimento é 98. Para 150 kits de duas peças e 57 minutos por corte, são quatro cortes e 228 minutos. O simulador e os custos usam o rendimento derivado. |
| Engenharia / Gestão | A ficha publicada fornece os minutos por kit de cada peça e etapa. O corte usa minutos por corte × peças por kit ÷ rendimento, como a aba 2, M. As demais etapas podem receber minutos na ficha e, quando ausentes, contribuem zero, como no roteiro da planilha. Custos agrega por etapa, aplica a respectiva taxa e arredonda o resultado monetário ao final. Duas etapas de 0,3 min a R$ 1/h somam R$ 0,01. |

A migração V31 recupera o vínculo de material nas remessas anteriores com correspondência única. Devoluções já confirmadas antes da atualização exigem conciliação com as entradas manuais existentes. Para levantar essas linhas, consultar `external_return` com `returned > 0` e `stock_movement_id is null`, cruzando fábrica e remessa com `external_shipment`. Publicações antigas permanecem imutáveis. A edição de uma nova versão permite registrar tempos adicionais e corrigir parâmetros antigos.

**Verificação de 27/11/2026.** Em PowerShell 7, `./scripts/setup.ps1` e `./scripts/verify.ps1 -Base 583b11d` terminaram com sucesso. Passaram 81/81 cenários obrigatórios, incluindo seis de paridade e dez jornadas no Chromium. A suíte final da interface aprovou 64/64 testes. A comparação direta das 11 linhas preenchidas da aba 14 reproduziu 34 cortes e 2.458 minutos. `python scripts/coverage.py --base cb6749c` também aprovou o mínimo de 90% por módulo nas mudanças desta correção.
