# 0021: a produtividade compara os minutos da ficha com as horas das equipes

Data: 15/12/2026. Situação: aceita; revista pela [0026](0026-inicio-e-fim-da-tarefa.md) quanto ao tempo por apontamento e pela [0049](0049-a-fabrica-sai-do-acesso.md) quanto ao módulo do horário da equipe, que é a Fábrica.

## Contexto

O cliente pediu a produtividade de cada setor e o registro da manutenção das máquinas. O ERP sabia quantas peças cada setor apontou, mas não quanto tempo ele tinha: não havia horário de trabalho, máquina nem parada. Cronometrar cada apontamento mudaria a rotina de todo operador.

## Decisão

- Produtividade = minutos produzidos ÷ minutos disponíveis, por setor e período. Produzidos são as peças boas × os minutos da etapa na versão da ficha que a OS seguiu. Disponíveis são as horas das equipes menos as de máquina parada.
- O horário é da equipe e fica no Acesso (`team_schedule`), com vigência e com o setor gravado: mudar o horário ou o setor hoje não altera o passado, e corrigir uma data passada mantém cada dia no setor que a equipe tinha nele. "Postos ao mesmo tempo" diz quantos trabalham juntos, em vez de contar os integrantes, que se repetem entre equipes.
- O contexto `productivity` não lê tabela de ninguém. Ele pede `StageOutput` à Produção e `StageTimes` à Engenharia, portas na API dele ([0002](0002-spi-na-api-do-consumidor.md)), e as horas a `SectorHours`, do Acesso. Os tipos delas (`OrderSheet`, `StageKey`) são próprios: usar os da Engenharia ou da Produção faria as APIs dependerem em ciclo.
- A etapa é identificada pelos índices do apontamento, não pelo nome: duas peças têm a etapa "Corte" com minutos diferentes.
- `StageTimes` lê a versão pelo número, na tabela das publicações: a excluída ([0020](0020-versao-publicada-pode-ser-excluida.md)) continua valendo para a OS que a usou.
- O dia sem nenhum apontamento na fábrica não conta horas. É o feriado sem cadastro de feriado; a tela diz quais dias ficaram de fora.
- A máquina é de um setor e a manutenção guarda o setor que ela tinha: o tempo parada sai das horas dele mesmo depois de a máquina mudar. A manutenção é lançamento, só se desfaz por estorno; a próxima preventiva é calculada das não estornadas, sem data gravada para manter em dia. Só o estorno vai ao histórico de acessos: ele muda uma conta já feita. A máquina e a preventiva excluídas saem das listas e ficam no banco.
- Registrar manutenção e cadastrar máquina são permissões separadas, e valem por setor.
- O que falta é dito, não escondido: peça de etapa sem minutos na ficha é contada à parte, e setor sem horário fica sem porcentagem.

## Alternativas

- Cronômetro por apontamento: mais exato, mas muda a rotina de todo operador.
- Contar as pessoas da equipe: automático e errado, porque três pessoas revezam numa máquina e as mesmas estão em várias equipes.
- Ler o horário do cadastro do setor: um lugar só, mas sem separar turnos.

## Consequências

- Passar de 100% é possível, quando o tempo da ficha é folgado, e aparece como é.
- Pessoas que vão para onde há serviço a cada dia entram divididas nos postos; a porcentagem de um setor sozinho pode enganar.
- O turno que passa da meia-noite é recusado: o apontamento da madrugada contaria no dia seguinte.
- O que o setor produziu antes do **Vale desde** entra na conta sem horas e sobe a porcentagem. A conta não descarta a produção: a linha do setor avisa em quantos dias faltou horário, e o administrador corrige a data.
- A parada desconta as horas do setor inteiro, não as do posto daquela máquina: num setor com várias máquinas, 2 horas de uma parada são 2 horas a menos do setor.
- `MachineryTest` e `MachineMaintenanceFlowTest` protegem as máquinas e as manutenções. `WorkedPeriodTest` protege a conta, `ProductivityFlowTest` o caminho do horário à porcentagem e `PortContractTest` as respostas das portas sem registro.

## Justificativa na documentação

A conta da produtividade é regra do cliente. A documentação sustenta como o tempo é guardado:

- [Java: LocalDate](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html): data sem hora nem fuso. A vigência do horário e o dia de produção são dias da fábrica, não instantes.
- [Java: ZoneId](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZoneId.html): guarda as regras que convertem um instante em data e hora locais. O apontamento gravado em UTC cai no dia certo da fábrica por ele.
