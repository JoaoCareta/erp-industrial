# 0026: o apontamento fecha o tempo que a pessoa levou na etapa, só no horário da equipe

Data: 17/12/2026. Situação: aceita. Revê, quanto ao tempo por apontamento, a [0021](0021-produtividade-e-manutencao.md) e completa a [0024](0024-produtividade-por-funcionario.md). Revista pela [0049](0049-a-fabrica-sai-do-acesso.md) quanto ao módulo do horário da equipe, que é a Fábrica.

## Contexto

O [ADR 0021](0021-produtividade-e-manutencao.md) descartou o cronômetro por apontamento porque mudaria a rotina de todo operador, e mediu a produtividade pelo tempo da ficha contra as horas das equipes. O cliente pediu o início e o fim da tarefa no Kanban: "na hora que ele começa a tarefa, o registro ali; na hora de mudar no Kanban a etapa, tem o registro da hora que terminou", sem ligar a máquina, e o tempo na Produtividade por funcionário. A rotina muda pouco: um clique em "Iniciar etapa", e quem esquece de iniciar informa quanto tempo levou. Por isso a alternativa do 0021 deixa de valer. O que o 0021 decidiu sobre a produtividade do setor continua.

O turno da equipe guardava entrada, saída e os minutos do intervalo, sem a hora em que ele começa (`Shift.breakMinutes`), e o relógio de um início que atravessa a noite e o almoço não é tempo trabalhado.

## Decisão

- **O início é por pessoa.** "Iniciar etapa" grava a conta e a hora do servidor em `production_stage_start`, na etapa (`pieceIndex`, `stepIndex`). Cada pessoa tem um início aberto por etapa; duas pessoas na mesma etapa são dois inícios. O cancelamento exige só a posse do início, além de `board.open` com a OS à vista e `board.report` em algum setor: quem mudou de setor ainda tira o que deixou aberto.
- **Encerrar a OS apaga os inícios abertos dela**, sob a trava do encerramento e sem fato: a OS encerrada não aceita início nem apontamento.
- **O apontamento fecha o tempo, inclusive o parcial.** Ele consome o início aberto da conta que aponta, grava `startedAt` e `workedMinutes` e o início deixa de existir. Para continuar, a pessoa inicia de novo. Só o início da própria conta fecha: o cartão continua "Em andamento" com o das outras.
- **Conta só o horário da equipe do setor da etapa.** Os minutos são o relógio do início ao apontamento, cortado pelos trechos de trabalho do setor em cada dia da fábrica: sem noite, sem almoço, sem fim de semana fora do horário. Equipes de turnos sobrepostos contam a sobreposição uma vez. Setor sem horário nenhum conta o relógio inteiro. Acesso publica os trechos pela porta `SectorShifts`, na hora da fábrica.
- **O setor da etapa é resolvido pelo id ou pelo nome**, como o Kanban faz: etapa cujo nome é o de um setor usa os trechos dele; id desconhecido cai no nome; etapa sem setor conta o relógio inteiro.
- **O "Início do intervalo" fica no turno.** É obrigatório quando há intervalo ("Informe o início do intervalo") e o intervalo cabe no turno ("O intervalo fica dentro do turno"). O turno gravado antes, sem ele, tem o intervalo no meio (7h às 17h com 90 min: 11h15 às 12h45) até o administrador salvar a equipe de novo. O turno sem intervalo não desconta nada.
- **Os minutos são gravados no apontamento.** Mudar o horário da equipe depois não muda o tempo de um apontamento feito, como a vigência do horário no 0021. A Produtividade soma o que está gravado, pela porta `StageOutput`.
- **Quem esqueceu de iniciar informa o tempo**, de 1 min a 99 h 59 (`WORKED_MINUTES_MAX = 5999`): "Quanto tempo levou" é obrigatório sem início aberto ("Informe quanto tempo levou") e fica marcado como "Tempo informado", para a gestão cobrar o esquecimento. Com o início da própria conta aberto, o tempo informado é ignorado.
- **Duas tarefas ao mesmo tempo contam inteiras nas duas**, sem dividir.
- **Só o administrador corrige o tempo**, no Histórico de apontamentos ("Corrigir tempo"). A correção é lançamento só de inclusão (`production_report_worked_fix`, como o estorno): a mais recente vale e o apontamento fica "corrigido pelo administrador". Apontamento estornado não tem tempo a corrigir. A correção vai ao Histórico de acessos (`production.report.worked`, "Corrigiu tempo do apontamento") com o valor antigo e o novo, e publica `StageWorkedCorrected`.
- **A eficiência é outra conta que a do setor.** Eficiência = Σ minutos da ficha ÷ Σ minutos medidos × 100, em porcentagem inteira, só nos apontamentos com tempo medido e com minutos na ficha. Passar de 100% é possível. Os apontamentos antigos, de antes do recurso, ficam "sem tempo medido": fora do tempo medido e da eficiência, com o aviso "N apontamentos sem tempo medido". O tempo informado entra e é contado à parte ("N tempos informados").
- **O apontamento de 0 min fica fora da Eficiência** (R12b): conta no tempo medido e como medido, mas nem os minutos da ficha dele entram em cima nem o zero embaixo.
- **Os fatos novos moram na `application`** da Produção: `StageStarted`, `StageStartCancelled` e `StageWorkedCorrected` ([0025](0025-fato-sem-consumidor-fica-na-aplicacao.md)).

## Alternativas

- Cronômetro por apontamento no 0021: rejeitado então por mudar a rotina de todo operador. Agora o início é um clique e o esquecimento tem saída, informar o tempo.
- Contar o relógio inteiro: um início às 16h10 apontado às 9h15 do dia seguinte daria 17 h 05; no horário da equipe, 3 h 05.
- Calcular o tempo na leitura, com o horário de agora: mudar a equipe reescreveria o passado. O valor fica gravado.
- Dividir o tempo entre duas tarefas simultâneas: o cliente achou que daria "muito pouco"; vale inteiro nas duas.
- Deixar o próprio funcionário corrigir o tempo: tira da gestão o que o tempo informado existe para mostrar.
- Pausa e retomada no meio da etapa: o horário da equipe já tira noite e almoço.

## Consequências

- A [0024](0024-produtividade-por-funcionario.md) diz que a pessoa não tem porcentagem porque "o horário é da equipe". Continua certo para a produtividade, que divide por horas de equipe, em postos. A eficiência é outra conta: o tempo da ficha ÷ o tempo medido da própria pessoa, sem horas de equipe. Ela mede a pessoa contra a ficha, não contra o horário, e a produtividade por pessoa continua sem existir.
- O comentário de desempenho do 0024 (o ano inteiro em 1,3 s) vale para a leitura anterior ao recurso e será medido de novo na fase final.
- Limites conhecidos:
  - O reenvio da chave de "Iniciar" depois que o início foi consumido ou cancelado recria o início, porque a linha apagada leva a chave junto. O front não reenvia sozinho.
  - Cancelar o início com um apontamento pendente faz o reenvio do pendente pedir o tempo, porque o início que ele fecharia já não existe.
  - Na tela da etapa, o "até agora" é o relógio da parede no mesmo dia; o início de outro dia mostra só a data e a hora, sem o tempo correndo.
- Quem aponta com o login de outra pessoa tem o tempo na conta dela, como no 0024.
- Protegem a decisão: `WorkedTimeTest` e `StageStartsTest` (regra), `TeamScheduleTest` e `PortContractTest` (trechos), `ProductionOrderTest`, `CommandRacesTest` e `PeopleProductivityFlowTest` (fluxos e corridas), `kanban.test.tsx` e `productivity-people.test.tsx` (telas).

## Justificativa na documentação

O início por pessoa e o tempo só no horário da equipe são regras do cliente. A documentação sustenta a conta:

- [Java: ZoneId](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZoneId.html): define as regras que convertem um instante em data e hora locais. O início e o apontamento chegam em UTC, e o corte pelos turnos é feito na hora da fábrica.
- [Java: LocalDate](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html): data sem hora nem fuso, a chave dos turnos de cada dia da fábrica.
- [RFC 7519, seção 4.1.2](https://www.rfc-editor.org/rfc/rfc7519.html): o `sub` identifica o titular do token no emissor, e é por ele que o início aberto é da própria conta.
