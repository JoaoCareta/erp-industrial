# Produtividade por setor e manutenção das máquinas

Data: 15/12/2026. Pedido 3 de 3 na ordem de entrega, o maior. Um PR próprio, com ADR novo para o contexto.

## Por quê

O cliente quer ver a produtividade de cada setor e registrar a manutenção, porque a preventiva de cada máquina faz parte do dia a dia. Hoje o ERP sabe quantas peças cada setor fez, mas não tem horário de trabalho, cadastro de máquina nem registro de parada.

## Objetivos

- Por setor e período: peças boas, perdas, horas disponíveis, horas produzidas e a porcentagem.
- Cadastrar o horário de cada equipe em Permissões › Equipes da unidade, onde o administrador já configura as equipes.
- Cadastrar as máquinas de cada setor e as preventivas delas, registrar manutenção preventiva e corretiva e ver o que venceu.
- Descontar a máquina parada das horas do setor.

## Fora do escopo

- Produtividade por pessoa, por máquina ou por turno.
- Hora extra, falta, férias, ponto. Cronômetro no apontamento.
- Custo de manutenção, peças de reposição e aviso fora desta tela.

## Anti-objetivos (falha mesmo que funcione)

- Mudar o horário hoje alterar a produtividade de meses passados.
- Contar as horas da mesma pessoa duas vezes porque ela está em várias equipes.
- Mostrar uma porcentagem baixa sem dizer que faltam minutos na ficha ou horário na equipe.

## Abordagens consideradas

**Como medir**
- **A. Horas produzidas ÷ horas do setor (escolhida pelo cliente em 15/12).** Usa os minutos da ficha e o horário das equipes.
- **B. Só peças e perdas.** Sem cadastro nenhum, mas não compara setores nem mostra ociosidade.
- **C. Cronômetro por apontamento.** Mais exato, mas muda a rotina de todo operador.

**Onde ficam as horas**
- **A. No cadastro da equipe, em Permissões (pedido do cliente).** As equipes já são os turnos: o Corte a Laser tem uma por turno.
- **B. No cadastro do setor.** Um lugar só por setor, mas não separa turnos.

**Quanta gente conta**
- **A. "Postos ao mesmo tempo", informado na equipe (escolha nossa).** Um número que o administrador conhece.
- **B. Contar os integrantes.** Automático e errado aqui: o laser tem 3 pessoas para uma máquina, e várias pessoas da Embalagem, da Expedição e da Montagem são as mesmas.

Quem é dividido entre setores entra dividido nos postos: seis pessoas para Montagem, Embalagem e Expedição podem ser 3, 2 e 1 postos, ou postos iguais em horários diferentes. **Pergunta ao cliente**: se elas vão para onde há serviço a cada dia, a porcentagem de cada setor sozinho engana, e o desenho ganha uma linha única para os setores que dividem pessoal.

## Desenho

### Horário da equipe (prévias `1-equipes.png` e `2-editar-equipe.png` em `output/previas-tres-pedidos/`)

Em Criar e Editar equipe, bloco "Horário de trabalho" entre o setor e os integrantes:

- Uma ou mais linhas com **Dias** (seg a dom), **Entrada**, **Saída** e **Intervalo (min)**. "Adicionar horário" e "Remover". Um dia só pode estar numa linha.
- **Postos ao mesmo tempo**: inteiro de 1 a 999, começa em 1, com a explicação do exemplo do laser.
- O resumo "39 h por semana" acompanha a digitação. O cartão da equipe mostra horas por semana, postos e os dias, ou "Sem horário cadastrado".
- A saída vem depois da entrada, no mesmo dia, e o intervalo é menor que o turno; o contrário é recusado com a frase do campo. **Pergunta ao cliente**: algum turno passa da meia-noite? Se passar, o apontamento da madrugada tem que contar no dia em que o turno começou, e isso entra no desenho.
- **Vale desde**: data, até hoje; vem com hoje. O bloco mostra desde quando vale o horário atual.
- O horário é opcional. Salvar a equipe sem mexer no bloco não grava horário de novo. Mesma permissão de editar equipe.

**Vigência.** O horário vale da data em "Vale desde" em diante e substitui o que houver dela em diante; os dias anteriores não mudam. Para ver a produtividade de semanas já apontadas, ou corrigir um erro, o administrador escolhe a data passada; nada volta sozinho para trás. A vigência guarda o setor da equipe naquele momento: mudar a equipe de setor, tirar o horário ou excluir a equipe encerra o anterior no dia e não apaga as horas passadas. Excluir o **setor** tira as horas dele da conta, e o que ele produziu passa à linha "Sem setor", como as outras telas já tratam setor excluído.

### Tela Produtividade (prévia `3-produtividade.png`)

Item novo no menu, depois de "Painel do turno". Abre com os últimos 7 dias, até ontem; período até 1 ano, com as frases do Painel.

Uma linha por setor com horário, produção ou parada no período:

| Coluna | Conta |
| --- | --- |
| Peças boas | apontadas e não estornadas, com o excedente |
| Perdas | perdidas, com as do excedente |
| Horas das equipes | soma, dia a dia, de (saída − entrada − intervalo) × postos das equipes do setor |
| Máquina parada | manutenções do setor, limitadas em cada dia às horas daquele dia |
| Disponível | horas das equipes − máquina parada |
| Produzido | peças boas × minutos da etapa na ficha da versão da OS |
| Produtividade | produzido ÷ disponível, sem casas decimais |

- Peça perdida não conta como produção; aparece ao lado.
- Passar de 100% é possível (tempo da ficha folgado) e aparece como é.
- Conta todo apontamento de etapa, de peça e do roteiro do produto. Nas etapas do produto a quantidade é de kits e os minutos são por kit. Serviço feito por terceiro não é apontamento do setor e fica fora. O que não tem etapa no roteiro não tem produção medida.
- O dia do apontamento é o da fábrica. Dias futuros não contam. Hoje conta o turno inteiro, com o aviso "Hoje ainda está em andamento".
- **Dia sem nenhum apontamento na fábrica inteira não conta horas** (feriado, recesso). A tela diz quais foram descontados, para ninguém estranhar a conta.

Avisos na própria linha:

- "240 peças sem tempo na ficha: a produtividade real é maior", quando a etapa não tem minutos na versão da OS.
- "Cadastre o horário em Permissões › Equipes", quando o setor produziu e não tem horário; a porcentagem fica "—". Também "—" quando não sobra hora disponível.
- Etapa sem setor resolvido (antiga ou de setor excluído) soma na linha "Sem setor", sem porcentagem, só para quem vê a fábrica inteira.

### Máquinas e manutenção (mesma tela)

- **Máquina**: nome (único entre as ativas do setor) e setor. Pode mudar de nome e de setor. "Excluir" tira das listas e mantém o histórico. Se o setor for excluído, a máquina fica "Sem setor", visível a quem vê a fábrica inteira, até ser movida.
- **Preventiva**: uma máquina tem quantas precisar. Nome do serviço, a cada quantos dias (1 a 3.650) e quando foi feita pela última vez. Pode mudar e ser excluída, com o histórico mantido.
- **Registrar manutenção**: máquina, serviço (uma preventiva dela ou "Conserto (corretiva)"), data (até hoje), tempo parada em minutos (0 a 1.440) e o que foi feito. Parada de vários dias é um registro por dia.
- **Estornar**: o registro não é editado nem apagado; o estorno tira da conta e devolve a preventiva à data anterior.
- Próxima = última feita + intervalo. Situação: "Vencida há 7 dias", "Vence hoje", "Em 10 dias"; as vencidas primeiro. Registrar fora do prazo recomeça a contagem da data feita.
- O tempo parado sai do setor que a máquina tinha na data do registro, uma hora por hora parada, mesmo com vários postos: uma máquina parada ocupa um posto.
- "Manutenções do período" segue o período da tela, paginada.

### Permissões

Módulo novo "Produtividade": **Consultar**, **Registrar manutenção** (inclui estornar) e **Cadastrar máquinas** (inclui preventivas), os três válidos por setor. Quem tem só alguns setores vê as linhas, máquinas e manutenções deles. O administrador tem tudo.

### Servidor

- **Horário** mora na plataforma de acesso (`platform/access`), com a equipe: tabela `team_schedule` (equipe, vale desde, setor, postos e os horários em JSON), na próxima migração de `db/platform`. Sem chave estrangeira para `access_team` nem para o setor, que são apagados de verdade: as horas do setor excluído saem na leitura. Salvar a equipe grava tudo na mesma transação e revisão, e a criação repetida só vale como repetição se o horário também for o mesmo (`AdminTeam.replays`).
- `platform/access-api` publica as horas por setor e dia de um período; o cálculo (vigência, intervalo, postos) é regra de domínio de `platform/access`.
- Contexto novo `erp/productivity`, com `erp/productivity-api` para os fatos (`PlantEvent`) dos comandos de máquina e manutenção e para as portas abaixo; dono de `machine`, `machine_plan`, `machine_maintenance` e `machine_maintenance_reversal`, na próxima migração de `db/erp`. Pacote `@erp/productivity` no front.
- Duas portas em `productivity-api`, pela regra da SPI na API de quem consome (ADR 0002), o que também evita crescer `production-api`, que está no limite do contrato:
  - **Produção** implementa a dos apontamentos vivos do período, somados por OS, peça e etapa com o setor, e a dos dias com apontamento.
  - **Engenharia** implementa a dos minutos: para as versões pedidas, numa leitura só, os minutos de cada etapa por índice da peça e do roteiro do produto.
- Os minutos não saem de `CompositionCatalog.kit`: ele lê só ficha de produto, uma versão por vez, e na ficha antiga soma as peças por nome de etapa. A leitura nova cobre a OS de produto, a de subproduto e a ficha antiga (minutos por kit da linha ÷ peças por kit), e continua achando versão excluída pela Engenharia (pedido 2).
- Comandos atômicos com chave de repetição, fato na auditoria depois da gravação, `@RequiresAction` e `@UnitRoutes` como o resto.

## Provas

- Domínio do horário: semana, postos, dia repetido, recusas, vigência (data passada, troca, mesmo dia, mudança de setor, fim).
- Domínio da produtividade: cada coluna, limite diário da parada, dia sem apontamento, etapa sem minutos, setor sem horário, estorno, excedente, etapa do produto, OS de subproduto, formato antigo, versão excluída.
- Domínio da manutenção: próxima data, atraso, estorno que devolve a data.
- Aceite: do horário em Permissões à porcentagem na tela; recorte por setor; equipe excluída mantém o passado; setor excluído vai a "Sem setor".
- Corrida: duas edições da equipe com horário; dois registros com a mesma chave; dois estornos.

## Com quem constrói

Nomes de rota e tipos, chaves das permissões, forma do resumo dos dias no cartão, índices.
