# Estoque de peças e excedente (item 2b)

Data: 08/12/2026. Item 2b do ajuste de etapas. Depende do item 1 (roteiro com etapas) e convive com o 2a.

## Por quê

O corte às vezes faz peças a mais. Hoje o sistema recusa: nenhuma etapa aceita mais do que recebeu, e peça não tem estoque. O cliente quer aceitar o excedente, decidir etapa a etapa se ele segue no roteiro ou vai para o estoque, e reaproveitar essas peças nas próximas OS.

## Objetivos

- A primeira etapa da peça aceita apontar **excedente** além do lote.
- Ao fim de cada etapa com excedente, o kanban pergunta se o excedente **segue para a próxima etapa** ou **vai para o estoque**. A pergunta se repete etapa a etapa até a última etapa da peça; o excedente que chega ao fim entra no estoque como peça pronta.
- O estoque de peças guarda **em que etapa a peça parou** ("Peça A · cortada", "Peça A · montada", "Peça A · pronta").
- A entrada vale o **custo médio da OS** por peça até a etapa em que a peça parou.
- Ao entrar no estoque, a peça é **reservada automaticamente** para a OS liberada há mais tempo que precisa dela e ainda não passou daquela etapa; ela entra no roteiro dessa OS na etapa seguinte. Sem OS que precise, fica livre.
- O Estoque ganha a aba **Peças** com inventário inicial, ajuste e estorno, para o responsável do estoque.

## Fora do escopo

- Consumo real e economia (2a). Retalhos (3). Kits a mais no roteiro do produto (o excedente nunca vira kit sozinho).

## Anti-objetivos

- Excedente contado como kit ou entrando no estoque de acabados.
- Reserva automática prender peça numa OS que já não precisa dela.
- Peça do estoque entrar numa OS pulando ou repetindo etapa.

## Situação atual (código)

O Planejamento já tem saldo de **peças prontas** por peça cadastrada: concluídas na última etapa das OS (`completedParts`) + movimentos manuais (inventário inicial, reserva, liberar reserva, montagem, montar reservadas, perda confirmada, estorno; `PUT /planning/movements/{key}`, fato `PartMoved`) − montadas; e a **separação para montagem** (`Separation`, `AssemblyStock`) reserva peças livres para kits de uma OS. A tela de movimentos de peças do Planejamento já faz inventário inicial e estorno.

## Abordagem escolhida

**A′ — ampliar o saldo de peças do Planejamento** (escolhida pelo cliente, no lugar da forma A após descobrirmos o saldo existente). O saldo de peças passa a ter uma dimensão **etapa em que a peça parou** ("pronta" é a de hoje). O excedente enviado ao estoque entra como movimento novo; a reserva automática usa a reserva de peças existente; separação, inventário e estorno continuam. Descartadas: contas de peça no razão de materiais (forma A — criaria um segundo estoque de peças paralelo ao do Planejamento), razão próprio (duplicação) e peça como material (confunde a ficha).

## Desenho

### Excedente no roteiro

- O apontamento da primeira etapa da peça aceita `excedente ≥ 0` além do saldo. O saldo das etapas seguintes passa a separar **lote** e **excedente**; o cartão do kanban mostra "100 + 5 excedente".
- Ao concluir excedente numa etapa que não é a última, o apontamento exige a escolha: **segue** (o excedente vira saldo da próxima etapa) ou **estoque** (entra na conta "peça · etapa atual").
- Etapas do meio não criam excedente: só recebem o que veio da anterior.
- Na última etapa da peça, o excedente concluído entra no estoque como "peça · pronta".
- Perdas no excedente funcionam como no lote.

### Custo da entrada

Custo por peça = (material baixado + tempo × R$/hora das etapas até a atual, na OS) ÷ peças concluídas nessas etapas. Valor gravado na entrada, como o custo do inventário inicial.

### Reserva automática

Na entrada de "peça P · etapa E": procura OS abertas e liberadas, da mais antiga para a mais nova, cujo roteiro tem P e que ainda não concluíram E para P (saldo disponível em E ou antes). Reserva até a necessidade restante da OS; o que sobrar vai para a próxima OS; o resto fica livre. A peça reservada aparece no cartão da etapa seguinte a E naquela OS como "do estoque", e a quantidade a cortar da OS diminui na mesma medida.

### Telas de peças

A tela de movimentos de peças do Planejamento passa a mostrar o saldo por peça **e etapa** (físico, reservado, livre, custo médio) e a aceitar inventário inicial e ajuste por etapa; o Estoque ganha a aba **Peças** com a mesma leitura e atalho para os movimentos. O responsável do estoque faz o inventário por ali.

### Regras de identidade, gatilho e custo

- A peça é identificada pelo cadastro (`partId`, estável entre fichas e versões); a etapa, pelo **nome** no roteiro da peça.
- Uma OS cujo roteiro daquela peça não tem a etapa E não recebe reserva automática daquela peça·E. A etapa "seguinte" é a seguinte no roteiro da OS destino.
- A reserva automática roda na **entrada** de peça·E e na **liberação** de uma OS; é desfeita no encerramento ou cancelamento da OS e a peça é reoferecida pela mesma regra.
- "Ainda não passou de E": a OS tem lote da peça ainda não concluído em E (saldo disponível em E ou antes).
- A OS que recebe peças do estoque corta menos na mesma quantidade e a **reserva de material dela diminui proporcionalmente** (devolve ao livre), para não gerar economia falsa no 2a. A peça sai do estoque no momento da reserva e vira saldo inicial da etapa seguinte a E naquela OS, marcado "do estoque"; o custo dela entra no custo da OS destino.
- Custo do saldo peça·E: **médio móvel** das entradas, como nos materiais. A entrada do excedente usa a fórmula de custo acima, contando o excedente no numerador e no divisor.
- O excedente são as unidades além do lote em cada apontamento; nas etapas seguintes o lote é consumido antes do excedente. A pergunta "segue ou vai para o estoque" aparece em cada apontamento que conclui excedente.

## Decidido pelo cliente

- Forma A′ (saldo de peças do Planejamento). Guardar a etapa em que a peça parou. Pergunta a cada etapa até o fim ou até guardar. Custo médio da OS. Reserva automática para a OS liberada há mais tempo que ainda não passou da etapa. Telas de inventário para o responsável do estoque.

## Escolhas minhas (corrigíveis)

- Só a primeira etapa da peça cria excedente.
- A OS que recebe peça do estoque corta menos e reserva menos material.
- Custo da entrada pela fórmula acima; saldo a custo médio móvel.
- Regras de identidade, gatilho e desfazer a reserva acima.

## Fica para quem constrói

- Como a dimensão "etapa" entra no saldo e nos movimentos do Planejamento (coluna nova, chave composta) preservando os movimentos antigos como etapa "pronta".
- Concorrência da reserva automática (bloqueio da peça e das OS candidatas, na ordem já usada pela separação).
