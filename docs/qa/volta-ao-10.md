# Volta ao 10/10: análise final, 07/12/2026

Branch `fix/volta-ao-10`, sobre o master `a9e929e` (depois dos PRs #40, #41 e #42). Plano: [plano-volta-ao-10.md](../plano-volta-ao-10.md). Esta é a tarefa 9.4: uma análise manual dos 10 itens do [Padrão 10/10](../../AGENTS.md) depois das fases 1 a 8, a correção do que ela achou e uma segunda análise, independente, sobre o resultado. A segunda análise deu notas abaixo de 10; pela regra da 9.4, cada desvio voltou para a correção, e a regra que o deixou passar ganhou um caso que reprova.

## Notas

| Dimensão | Segunda análise | Final | O que fechou |
|---|---|---|---|
| Arquitetura modular | 10 | 10 | Nenhum desvio |
| Acoplamento | 9,5 | 10 | Custo e quantidade tipados nos contratos (C1) |
| DDD estratégico | 9,5 | 10 | O resumo de acesso sai como `Shown`, escrito na web (B5) |
| DDD tático | 9,5 | 10 | Período validado só no domínio (B6), pendente de terceiros conferido contra o domínio (A6), centavos do canal no kernel (B4) |
| Clean Architecture | 9,5 | 10 | Recusas fora dos adaptadores (B6), dinheiro do domínio de Custos como `Money` (B3) |
| Clean code | 9 | 10 | Sem `NOSONAR` (B1), sem `!` nos testes do front (B2), KDocs no lugar (B7), atalhos do kernel (B8) |
| Atomicidade | 9,5 | 10 | A recontagem tira kits com teto (A14c), e o `@Races` só conta a rota que a corrida chamou (A14b) |
| Leituras e escala | 8,5 | 10 | O Painel lê só as fichas de kit (B9), a janela de um material lê só ele (A7), quem espera vaga no Painel não segura conexão (B10) |
| Testes | 9 | 10 | Corrida conferida de fato, leitura em laço pega com uma linha (A14d), pendente SQL × domínio com teste |
| Documentação | 9 | 10 | Este documento, a receita cita cada regra, o ADR 0013 sem exceção aceita, KDoc do `ReportGate` corrigida |
| Manutenção | 9 | 10 | Os falsos negativos das regras de texto (os "Em parte" da tabela abaixo) ganharam caso; um só contorno do JaCoCo |
| Features novas | 9,5 | 10 | A receita aponta para cada regra, e os pontos cegos viraram regra |

A nota final vale para o HEAD verificado na seção [Verificação](#verificação).

## O que a primeira análise achou e como foi corrigido

A primeira análise leu o código do HEAD sem confiar nas mensagens de commit e achou 14 desvios. Cada um ganhou um commit, e, pela regra da 9.4, a regra do harness que o deixou passar ganhou um caso que reprova.

| # | Desvio | Correção | Regra que passa a pegar |
|---|---|---|---|
| 1, 2 | Dinheiro cru em contrato (`referencePrice(): BigDecimal?`) e `Money` desmontado em `SalesService` (`price: String?`) | `Money` no contrato e na resposta de `application` | `moneyTravelsTypedInContracts` olha também o tipo de retorno e as respostas de `application` |
| 3 | "Custo unitário estimado", "Preço de referência · canal" e "Comissão · canal" montados no domínio de Custos | `Shown.Label`, escrito em português só no `ValueJson` | `screenTextStaysOutOfTheBack` reprova `Shown.Plain("...")` com texto fixo |
| 4 | `ensure` dentro de `PlanningApi.browserOffset` | A conferência do fuso mora no `Inputs.kt` do núcleo, ao lado da data de negócio | `refusalsAreBornInTheDomain` olha também os pacotes `api` |
| 5 | Contas de saldo em `application` (`physical - reserved`, repetidas, uma com regra diferente) | `FinishedBalance.of`, `ProductionOrder.receivable`, `KitBalance.unreserved`, `MaterialLedger.available` | `balancesAreCountedInTheDomain` |
| 6 | O pendente de Terceiros em três lugares, um deles sem o complemento | Uma conta só no SQL, igual à de `ExternalLot.pending` | `ProductionOrderTest.theSummaryPendingIsTheSumOfEachLotPending`: com perda e complemento nos dois contratos, o pendente do resumo (SQL) é a soma do pendente de cada lote (domínio) |
| 7 | A reposição lia todos os materiais da fábrica para escolher um | `MaterialBalances.between(..., material)` lê só o extrato e as reservas do material | Teste de regressão no `StockLedgerRegressionTest` |
| 8 | Tetos renomeados para escapar da regra (120 do canal, 80 da etapa, 160 do nome) | `Limits.SALE_CHANNEL`, `Limits.STEP_NAME`, `Limits.NAME` no núcleo | `constantsHaveOneHome` compara o conceito no nome, não só o nome |
| 9 | Arredondamento a centavos copiado em `InternalCost` | `roundedToCents` e `dividedToCents` no núcleo | `moneyIsRoundedInTheKernel` |
| 10 | Conta e formatação de dinheiro no front fora do `@erp/shared` | `totalCents`, `priceOf`, `netOf`, `discountOf`, `shareOf` e os demais em `@erp/shared` | ESLint: soma com nome de dinheiro, `toFixed`, `"R$ " +` e percentual à mão |
| 11 | Números soltos no SQL (`left(name,160)`, `interval 1 minute`, `9223372036854775807`, `char(36)`) | Parâmetro ou constante com nome | `sqlNumbersHaveNames` |
| 12 | `@Suppress("CyclomaticComplexMethod")` num teste | A função perdeu a complexidade | `lintIsNeverSilenced` |
| 13 | Nove tipos do domínio sem linha no glossário | Linhas no [glossário](../glossario.md) | Fica com a revisão, por desenho (ADR 0013) |
| 14 | Pontos cegos do harness | `noQueryInALoop` só toma o verbo inteiro como gravação; o `RaceRoutes` reprova o `@Races` cuja rota o teste não chama | Os dois com caso no `HarnessSelfTest`; os dois restantes viraram regra na segunda rodada (A14c e A14d) |

## O que a segunda análise achou e como foi corrigido

A segunda análise, feita por um agente sem acesso às conclusões da primeira, conferiu os 14 desvios no código e na regra e achou desvios novos. Cada linha abaixo é um commit; a coluna da direita é o caso que passa a reprovar.

| Achado | Correção | Regra que passa a pegar |
|---|---|---|
| A1, C1: custo e quantidade como `BigDecimal` e `String` crus nos contratos | Quantidade (minutos inclusive) é `Quantity` nos quatro contratos, e o custo unitário é o `UnitCost` do kernel (12 casas, meio para cima, iguais pelo valor); o JSON das respostas não muda | `decimalsTravelTypedInContracts` reprova `BigDecimal` em qualquer posição de um `-api`, mesmo dentro de genérico, e quantidade em `String` |
| A5: a regra de saldo só via o nome à esquerda do `-` | Nenhum código mudou: o atual já não tinha nenhum caso | `balancesAreCountedInTheDomain` pega `minus`, soma seguida de subtração, nome com prefixo ou sufixo e `ordered`, `remaining`, `shipped`, `pending` |
| A6: o pendente de terceiros em domínio e SQL sem teste que os amarre | Nenhum, o SQL batia | `ProductionOrderTest`: com devolução, perda e complemento nos dois contratos, o pendente do resumo é a soma do pendente de cada lote |
| A7: a janela de saldos de um material listava a fábrica inteira | `MaterialStock.listed` lê só o material pedido | `MaterialWindowQueryTest` falha se a janela listar a fábrica |
| A8: `SUPPLIER_LENGTH = 160` contra `NAME = 160` passaria | Nenhum código mudou | `constantsHaveOneHome` reprova o comprimento do kernel copiado com outro nome |
| A10: `commission`, `payment`, `tax` e `margin` fora da regra de dinheiro do front | `bpsDecimal` no `@erp/shared` | ESLint, com caso errado e certo no `lint-rules.test.ts` |
| A12, B1: `NOSONAR` no `rotate_secrets.py` e `@Suppress("all")` aceito | O endereço de loopback sai do `urlunsplit` | `sonarIsNeverSilenced` e `lintIsNeverSilenced` com `"all"` |
| A14b: o `@Races` aceitava a rota chamada na preparação | O `RaceRoutes` guarda a thread do teste | `racesCountOnlyOtherThreads` |
| A14c: baixa de kits como soma de delta negativo (`produced=produced+?`) | Retenção, baixa e resolução com teto e contagem conferida (`FinishedDebit`) | `debitsHaveACeiling` reprova a função do adaptador que recebe delta com sinal |
| A14d: o `noQueryPerRow` só vê a consulta por linha com mais de duas linhas | Nenhum código mudou: não havia leitura em laço nos repositórios | `noQueryInALoop` também nos `adapters`, com qualquer número de linhas |
| B2: 71 `!` de não nulo nos testes, e2e e operações do front | `checkNotNull` de `tests/support` | ESLint sem o `off` nessas pastas, com caso por pasta |
| B3: dinheiro do domínio de Custos como `String` | `Money`, com o mesmo JSON | `moneyTravelsTypedInContracts` olha também o `domain` |
| B4: `divide(..., 0, HALF_UP)` próprio nos canais de venda | `dividedToNearest` no kernel | `moneyIsRoundedInTheKernel` reprova a divisão ao inteiro fora do kernel |
| B5: "Toda a unidade", "Sem acesso" e a lista com vírgula montados no domínio do Acesso | `Shown.Reach` e `Shown.Granted`, escritos pelo `ShownText`; o JSON da ficha não muda | `screenTextStaysOutOfTheBack` reprova a lista juntada com `", "` |
| B6: recusa no controller (período e métrica do Painel, corpos de Custos, Produção e Terceirização) e na persistência | Regra com nome no domínio; o teto de 1 ano do período gerencial vai para o `ManagementQuery` | `refusalsAreBornInTheDomain` olha os `adapters` |
| B7: KDocs separados da declaração | Cada um voltou para a sua | `docsSitOnTheirDeclaration` |
| B8: `plain()` refeito e dois contornos do JaCoCo | `notFound`, `conflict`, `forbidden` e `plain()` do kernel | `kernelHelpersAreReused` |
| B9: o Painel desserializava todas as versões de todas as fichas a cada 30 s | `kitSheets`: o banco filtra a publicação sem saída intermediária antes de ler o corpo | `ProductionOrderTest`: a ficha com saída intermediária fica de fora já na leitura |
| B10: o `ReportGate` esperava vaga segurando a conexão | O portão vai para `application`, e a transação abre depois da vaga | Teste que prova que o pedido recusado não abriu transação |
| B11: este documento não existia, e a receita não citava quatro regras | Este documento; a receita cita cada regra nova | Revisão, por desenho (ADR 0013) |

Os nomes A, B e C são as seções da segunda análise: A, os 14 desvios conferidos de novo; B, os desvios novos; C, as decisões de "não mudar" revistas.

## Achados da verificação

O estágio Fast reprovou uma vez "seleciona outro usuário e reflete o perfil e o resumo fornecidos". Não era só o teste: na tela de acessos, quando a lista chegava, o efeito que mostra a primeira pessoa podia rodar depois de um clique e trocar a pessoa escolhida pela primeira. Sob carga, 1 em 8 execuções falhava. O efeito passou a decidir pelo valor atual, com um teste que prova a regra sem depender do tempo.

A integração reprovou um número de 51 dígitos que o `EntryIntegrityTest` esperava recusar. Era defeito em produção: o Spring cria a fábrica do `JsonMapper` antes de ler os personalizadores, e um bean que pede o mapper cedo (o `KeycloakDirectory`) o fazia nascer sem os `READ_LIMITS` da auditoria 2.13. Os limites agora entram num pós-processador da fábrica de beans, e o `ReadLimitsTest` reprova sem o conserto.

O primeiro caso do `lint-rules.test.ts` carregava o ESLint dentro dos 5 s dele e, com a máquina carregada, reprovou 2 vezes em 7. A carga foi para um `beforeAll` com tempo próprio.

O retrato do JSON do domínio (`domain-json.txt`) grava valores de exemplo pelo tipo do campo: um `String` sai como `"finalTotal-a"`, um `Money`, como `"7.25"`. Tipar o dinheiro de Custos (B3), o resumo de acesso (B5) e as quantidades dos contratos (C1) trocou só esses exemplos; chaves, ordem e forma não mudaram, e o JSON das respostas HTTP também não.

## Decisões

Itens do plano que não viraram a mudança escrita, porque ela mudaria o que a tela mostra (restrição global do plano), ou porque o plano apontava o lugar errado.

- **3.11, `publishedProducts` e `sheets(group)` com todas as versões.** Custos e a criação de OS (que escolhe a versão) mostram cada versão publicada. Ler só a vigente tiraria opções dessas telas. A tabela `publication` cresce uma linha por publicação, não por uso. A montagem do Painel, que se atualiza a cada 30 s, passou a ler só as fichas de kit (B9).
- **Busca de produto por nome nas vendas, em memória.** `SalesService` filtra os produtos do grupo por `Text.key(nome)`, que ignora caixa e acento. A coluna `item.name` usa a collation `utf8mb4_nopad_bin`, sensível aos dois: levar a busca para o SQL mudaria o que ela acha, ou exigiria uma migração com coluna normalizada, fora do que o plano permite. O cadastro de produtos é `bounded`.
- **3.12, soma do período do Painel.** A tela gerencial mostra cada lançamento do período e o total, e o total sai das mesmas linhas já lidas (`ManagementQuery.period`). Somar no SQL acrescentaria uma consulta, e agrupar por dia e tipo mudaria a resposta. As duas premissas desta decisão estavam erradas na primeira versão, e a segunda análise as achou: o teto de 1 ano do período gerencial estava no controller, e o `ReportGate` esperava vaga segurando a conexão. Agora o teto mora no `ManagementQuery` (B6) e a transação só abre depois da vaga (B10): no máximo 3 leituras do Painel ao mesmo tempo, 10 s por consulta, e o resto do pool fica livre.
- **4.8, regra do controller do Painel.** O plano citava o `ShiftQuery.visibleKinds`, mas a regra do controller era de métrica gerencial, não de tipo de evento do turno: ela mora em `ManagementMetric.requiredField`.
- **6.2, casa do `MAX_OFFSET_MINUTES`.** Continua num lugar só, mas no `Inputs.kt` do núcleo, ao lado da data de negócio, e não na `planning-api`: a conferência do fuso recusa, e recusa não mora em contrato (desvio 4).
- **ADR 0008, exceções de forma.** O custo unitário guarda a precisão intermediária (`UNIT_COST_SCALE`) e os preços e a taxa fixa dos canais de venda ficam em centavos `Long`; as duas formas estão previstas no ADR. A forma crua não: entre os contextos, o custo unitário viaja como `UnitCost` (C1), e dentro do módulo a conta segue em `BigDecimal`.
- **Rótulos do `PermissionCatalog`.** Ficam em `platform/access`: são o vocabulário do catálogo de permissões, que o banco e a tela compartilham, e não texto montado pela regra. O resumo que juntava esses rótulos virou `Shown` (B5).
- **`@Suppress` do compilador.** `NOTHING_TO_INLINE` é aviso do compilador, não regra do harness, e pode ser calado; o `lintIsNeverSilenced` só reprova detekt e ktlint. Ele aparece só nos atalhos `inline` do kernel, o único contorno do JaCoCo que sobrou (B8).
- **Leitura em laço feita por outra classe.** O `noQueryInALoop` segue as chamadas dentro da própria classe. A leitura por elemento feita por outra classe chamada dentro do laço escapa dele e, com até duas linhas, do `noQueryPerRow`. Uma regra que comparava a mesma rota entre requisições (uma leitura contra duas) foi medida na integração e descartada: os 31 casos que ela acusou eram a autoridade de duas contas na mesma requisição (quem age e a pessoa editada), não linhas. O limite está no ADR 0013.
- **Tamanho dos arquivos de teste.** O limite de 250 linhas vale para o código de produção (`contractsAndFilesStaySmall`). Testes são roteiros lineares, como o ESLint também trata; o `ProductionOrderTest` (3.387 linhas) e o `UserAdministrationTest` (1.119) seguem grandes. Dividi-los não muda nenhuma regra e fica para quando forem mexidos.

## Verificação

No HEAD `1d5fb3f`, o último commit de código da branch, um estágio de cada vez (os commits seguintes mudam só inventário, mapa, grafo e este documento):

| Estágio | Resultado |
|---|---|
| Fast (`verify.ps1 -Stage Fast`) | Scripts e `ruff` limpos; arquitetura e unitários de todos os módulos; front com lint, tipos e 394 testes em 42 arquivos; `schema.d.ts` regenerado sem diferença |
| Integração e retratos | 32 classes de integração e os 3 retratos, 268 testes, nenhuma falha. Dos 8 pulados, `RecentUpgradeTest` e `ServerCollationTest` rodam no ensaio de upgrade do mesmo estágio, que passou; o `CutoverTest` só roda no ensaio do corte das migrações (`ERP_CUTOVER`), fora do verify. Retratos do sistema e do HTTP idênticos aos comitados: o JSON das respostas não mudou com os tipos novos (B3, B5, C1) |
| E2E (Terminal, JDK 25) | Retrato das telas, 25 jornadas e o histórico, nenhuma falha |
| Operations (Terminal, JDK 25) | 2 testes, nenhuma falha |
| Inventário e mapa | 1.054 testes, inventário completo; mapa de comportamento completo |

Mutação, cada uma sozinha na máquina, com piso de 90%:

| Pitest (back) | Nota | Stryker (front) | Nota |
|---|---|---|---|
| `platform/kernel` | 95,0% | `access` | 99,59% |
| `platform/access` | 96,8% | `costs` | 99,51% |
| `erp/costs` | 96,2% | `dashboard` | 97,97% |
| `erp/dashboard` | 92,9% | `engineering` | 99,50% |
| `erp/engineering` | 95,6% | `outsourcing` | 100% |
| `erp/outsourcing` | 98,2% | `planning` | 99,15% |
| `erp/planning` | 96,6% | `production` | 99,46% |
| `erp/production` | 97,1% | `sales` | 100% |
| `erp/purchasing` | 94,3% | `shared` | 96,43% |
| `erp/sales` | 100% | `stock` | 97,06% |
| `erp/stock` | 92,9% | | |

O que a verificação achou e foi corrigido antes desta tabela:
- O Pitest do kernel caiu para 89% com o `Shown.Reach` e o `Shown.Granted` (B5): os testes do kernel não liam o que as variantes do `Shown` carregam. O teste que conferia o `Plain` passou a conferir as demais (95%).
- A primeira rodada do Stryker no `access` teve 27 timeouts, com outra compilação na máquina; sozinha, deu 244 mortos, 1 sobrevivente e nenhum timeout.
- O mapa de comportamento do Acesso citava os dois testes do guarda que a tarefa 4.10 juntou; a prova passou a ser o repasse do guarda e a regra no domínio (`AuthorityTest`).
