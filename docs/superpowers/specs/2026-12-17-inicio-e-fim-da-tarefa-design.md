# Início e fim da tarefa no Kanban: desenho

Data: 17/12/2026. Pedido do cliente por áudio, opção A escolhida pelo usuário, prévia aprovada pelo cliente
(`output/previa-inicio-e-fim-da-tarefa/`, cinco prints) e respostas do cliente às perguntas da prévia.

## O pedido

"Na hora que ele começa a tarefa, o registro ali; na hora de mudar no Kanban a etapa, tem o registro da hora que terminou. Não
precisa linkar com a máquina." O tempo medido vai para a Produtividade por funcionário.

## Decisões do cliente e do usuário

1. **Iniciar etapa.** Na tela da etapa (cartão do Kanban), quem pode apontar clica em "Iniciar etapa". Grava a conta e a hora do
   servidor. Cada pessoa tem o seu início: duas pessoas na mesma etapa são dois inícios.
2. **O apontamento fecha o tempo.** O apontamento seguinte da mesma pessoa na mesma etapa grava o início e os minutos trabalhados,
   e o início deixa de estar aberto. Apontamento parcial também fecha; para continuar, a pessoa clica em Iniciar de novo
   (cliente: "quando ela reiniciar, começar a contagem de novo").
3. **Esqueceu de iniciar: informa quanto levou.** Sem início aberto, o apontamento pede "Quanto tempo levou" (horas e minutos),
   obrigatório. O tempo fica marcado como informado, para a gestão cobrar o esquecimento (cliente: "o que importa é o tempo que
   durou").
4. **Só o horário da equipe.** Os minutos do relógio contam só dentro dos horários das equipes do setor da etapa no dia (sem noite,
   sem almoço, sem fim de semana fora do horário). Setor sem horário nenhum: conta o relógio inteiro.
5. **Duas tarefas ao mesmo tempo:** o tempo vale inteiro para as duas, sem dividir (cliente: "isso vai ser muito pouco").
6. **Correção só pelo administrador.** O funcionário não altera o tempo depois de apontar. O administrador da fábrica corrige o
   tempo de um apontamento no Histórico de apontamentos; a correção vai ao Histórico de acessos com o valor antigo e o novo.
7. **Cancelar início.** Quem iniciou por engano cancela o próprio início antes de apontar. O cancelamento exige só a posse do
   início, além de `board.open` com a OS à vista e `board.report` em algum setor; não exige o setor da etapa. Assim, quem mudou de
   setor ainda tira o próprio início.
8. **Cartão do Kanban.** "Em andamento desde 08:12", com os nomes de quem iniciou para quem tem `board.data.people`.
9. **Produtividade por funcionário.** Colunas novas "Tempo medido" e "Eficiência" (tempo da ficha ÷ tempo medido). A lista de
   apontamentos da pessoa ganha "Início" e "Tempo medido".

## O que falta no sistema e a decisão técnica

- **A hora do almoço não existe.** O turno da equipe guarda entrada, saída e os minutos do intervalo, sem a hora em que ele começa
  (`Shift.breakMinutes`). Para descontar o almoço, o turno ganha "Início do intervalo". Turno gravado antes, sem ele, conta o
  intervalo no meio do turno (7h às 17h com 90 min: 11h15 às 12h45) até o administrador salvar a equipe de novo; ao salvar, o
  campo é obrigatório quando há intervalo.
- **Os minutos são calculados e gravados no apontamento.** Mudar o horário da equipe depois não muda o tempo de um apontamento já
  feito (como a vigência do horário, ADR 0021). A Produtividade soma os minutos gravados; o histórico da etapa e o do administrador
  mostram os mesmos.
- **Apontamentos antigos não têm tempo.** Ficam fora do tempo medido e da eficiência, com o aviso "N apontamentos sem tempo medido".
- **Eficiência** = Σ minutos da ficha ÷ Σ minutos medidos × 100, só nos apontamentos com tempo medido e com tempo na ficha;
  porcentagem inteira, como a produtividade do setor. Passar de 100% é possível.
- **Limite conhecido: a chave de "Iniciar" não é guardada depois que o início sai.** Reenviar a mesma chave depois que o início foi
  consumido pelo apontamento ou cancelado cria o início de novo, porque a linha apagada leva a chave junto. O front não reenvia
  sozinho.

## Fora do escopo

- Ligação com máquina e tempo real.
- Pausa e retomada no meio de uma etapa (o horário da equipe já tira noite e almoço).
- Tempo medido e eficiência na linha do setor.
- Correção do tempo pelo próprio funcionário.
