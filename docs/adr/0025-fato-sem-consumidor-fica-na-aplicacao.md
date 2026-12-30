# 0025: o fato que nenhum outro contexto consome fica na `application`

Data: 17/12/2026. Situação: aceita. Revê, quanto aos fatos, o [0012](0012-modulos-por-contexto.md), que punha "contratos, fatos e portas" no `-api`.

## Contexto

O [ADR 0012](0012-modulos-por-contexto.md) pôs os fatos (`PlantEvent`) no `-api` de cada contexto, e o `AGENTS.md` e o `como-criar-feature.md` repetem a regra. O [ADR 0013](0013-harness-confere-o-comportamento.md), item 8, limita o `-api` a 250 linhas de código (`ModuleGraphTest.contractsAndFilesStaySmall`). Em 17/12/2026 a `production-api` estava com 250 de 250, e o início e fim da tarefa precisava de mais fatos e de tipos novos na resposta do Kanban. Os 8 fatos da Produção só são publicados pela própria Produção; o único ouvinte é o `PlantChangeRelay` do painel, que escuta o `PlantEvent` genérico e não conhece nenhum fato pelo nome.

## Decisão

- O fato que só o próprio contexto publica e que nenhum outro contexto consome mora na `application` do contexto, ao lado dos serviços que o publicam. Na Produção, `erp/production/src/main/kotlin/erp/production/application/ProductionFacts.kt`.
- O fato vai para o `-api` no dia em que outro contexto passar a escutá-lo pelo tipo, no mesmo PR que cria esse ouvinte.
- O painel não conta como consumidor: o `PlantChangeRelay` escuta o `PlantEvent` genérico, que continua em `erp.shared.kernel`.
- O resto do 0012 não muda: o fato continua sendo um `PlantEvent`, publicado depois de gravar (`FactDiscipline`), e contratos e portas seguem no `-api`.
- Precedente: o [ADR 0017](0017-etapa-e-reserva-automatica-no-estoque-de-pecas.md) tirou da `production-api` os tipos que nenhum outro contexto usava (`MaterialAvailability` para o domínio, `StageReportEntry` para a aplicação).

## Consequências

- Os 8 fatos da Produção (`OrderCreated`, `OrderReleased`, `OrderClosed`, `StageReported`, `StageReportReversed`, `KitsReceived`, `ReceiptRecounted`, `RecountResolved`) saíram da `production-api`, que foi de 250 para 235 linhas. Os novos do início e fim da tarefa nascem na `application`: `StageStarted`, `StageStartCancelled` e o `StageWorkedCorrected`, da correção do tempo pelo administrador.
- Desde 30/12/2026, a decisão vale para todos os contextos: cada um guarda os seus na `application`, em `<Contexto>Facts.kt`, e o Acesso, em `AdministrationChanged.kt`. Nenhum tem ouvinte de fora pelo tipo. Vendas só publicava fatos, e a `sales-api` deixou de existir; volta no dia em que outro contexto precisar de algo de Vendas.
- O `-api` guarda só o que outro contexto usa, e o limite de 250 linhas volta a medir contrato, não fato interno.
- Quem procura os fatos de um contexto olha a `application` dele e, quando houver um com ouvinte de fora, o `-api`. O mapa de comportamento (`docs/comportamento/`, seção "Fatos publicados") continua listando todos.
- `ModuleGraphTest.contractsHoldOnlyWhatOthersUse` ([ADR 0047](0047-contrato-por-consumidor.md)) reprova o fato no `-api` que nenhum outro contexto importa. No sentido contrário, o ouvinte novo de outro contexto não compila importando um fato da `application`: pelas regras D2 e D4 do 0012, só o `erp/app` depende do módulo de implementação da Produção (`ModuleGraphTest`). É o sinal de que o fato tem de ir para o `-api`.

## Justificativa na documentação

- [Gradle: api e implementation](https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html): o que é de uso interno fica na implementação e não chega à compilação de quem consome. O fato que ninguém de fora escuta é interno.
- [Spring: eventos](https://docs.spring.io/spring-framework/reference/7.0/core/beans/context-introduction.html): o tipo do parâmetro do ouvinte diz qual evento ele recebe. O Painel escuta o `PlantEvent` genérico e recebe os fatos sem importar a classe de cada um.
