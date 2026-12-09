# Consumo real e economia da produção (item 2a)

Data: 08/12/2026. Item 2a do ajuste de etapas. Depende do item 1 (`2026-12-08-etapas-do-roteiro-design.md`): usa o parâmetro **material da etapa**.

## Por quê

O operador gasta mais ou menos material do que a ficha prevê. Hoje o apontamento aceita um consumo de um material por vez e o encerramento da OS devolve a reserva que sobrou sem mostrar nada. O cliente quer ver, em cada OS, quanto economizou e quanto gastou a mais, onde, e em reais.

## Objetivos

- No kanban, o apontamento da etapa mostra **todos os materiais previstos da etapa** já preenchidos com o previsto para a quantidade apontada; o operador corrige para o real.
- No **encerramento da OS**, o operador aponta sobras e perdas de cada material da OS, inclusive os da lista do produto (que não pertencem a etapa nenhuma).
- A OS mostra **Economia**, **Excesso** e **Economia líquida** (economia − excesso; quando negativa, "Excesso líquido" em vermelho) no topo; clicar abre a aba **Consumo** com previsto, real, diferença e R$ por material, e o detalhe por etapa ao expandir a linha (tela A+B aprovada).
- Consumo acima do reservado sai do saldo livre; **sem saldo livre, o apontamento é aceito, o estoque fica negativo e um alerta é gerado** para quem cuida do estoque.
- Apontamento errado pode ser **estornado** (quantidade e consumo), com a mesma regra de chave e auditoria dos estornos do Estoque.

## Fora do escopo

- Estoque de peças, excedente e reserva automática (item 2b).
- Retalhos (item 3).

## Anti-objetivos

- Material baixado duas vezes (no apontamento e de novo no encerramento).
- Economia calculada com preço diferente do usado na simulação de custos.
- Quem não pode ver custos enxergar R$.
- Operador travado por falta de saldo de material que ele já gastou.

## Situação atual (código)

- A OS reserva os materiais na liberação; o apontamento (`StageCommand.consumption`) baixa um material do reservado; o encerramento devolve a reserva restante ao estoque (`OrderClosed`).
- A baixa do reservado é condicional (`requireReservedConsumed`): sem reservado suficiente, recusa.
- O custo de material da simulação usa o preço médio das compras ou o custo do inventário inicial.

## Desenho

### Previsto

Previsto de um material numa etapa, para um apontamento de `q` peças: `quantidade por kit × q ÷ peças por kit` (etapa do produto: `peças por kit = 1`). Previsto da OS = soma por material da reserva feita na liberação.

### Apontamento no kanban

`StageCommand.consumption` vira uma lista (um item por material, material sem repetir). A tela preenche com o previsto dos parâmetros material da etapa; o operador pode zerar, alterar ou incluir outro material da OS. Gravar com a lista vazia é permitido (etapa sem material).

Baixa: primeiro do reservado da OS; o que passar do reservado sai do saldo livre; o que passar do livre deixa o físico negativo e publica um alerta (`StockWentNegative`: material, OS, quantidade) visto no painel e no Estoque. A recusa "Saldo reservado insuficiente" deixa de existir para o apontamento.

### Encerramento

"Encerrar OS" abre a conferência: por material da OS, o previsto, o já baixado e dois campos, **sobra** (volta ao livre; padrão = reservado restante) e **perda** (baixa adicional). Confirmar grava as baixas, devolve o resto da reserva e encerra. O comportamento atual (devolver a reserva) é o caso "sem perda".

### Economia e excesso

Por material e por etapa: `diferença = real − previsto` da quantidade **já apontada** (o previsto acompanha o que foi produzido, não o lote inteiro, até o encerramento). Diferença negativa soma em **Economia**, positiva em **Excesso**, valoradas pelo custo médio do material na data do apontamento (o mesmo da simulação). Perda do encerramento soma em Excesso; sobra não soma (é a reserva não usada, já fora da diferença).

Quem não tem o campo de custos vê quantidades, sem R$.

### Estorno

Estornar um apontamento devolve as quantidades de peças à etapa e o consumo ao estoque (primeiro ao reservado, até o reservado original; o resto ao livre). Estorno de estorno é recusado. Auditado.

### Regras de detalhe

- **Estoque negativo:** o físico pode ficar negativo só pelo apontamento de consumo; enquanto o livre de um material estiver negativo, novas reservas dele são recusadas com a mensagem de saldo insuficiente. O alerta fica aberto até o livre voltar a ≥ 0 (compra, ajuste ou estorno) e então se fecha sozinho. Consumo sem lote interno disponível usa o custo médio do material. As restrições do banco que impedem saldo negativo mudam só para o físico da conta de material.
- **Material da lista do produto:** no encerramento, o operador informa o **consumo real** (preenchido com o previsto proporcional aos kits produzidos); só esse valor é baixado e o resto da reserva volta ao livre. Para os materiais de etapa (já baixados nos apontamentos), o encerramento pede **sobra** (volta ao livre) e **perda** (baixa adicional, soma em Excesso).
- **Previsto** de um apontamento conta concluídas **+ perdidas** (a peça perdida também gastou material).
- **R$** gravado no apontamento (snapshot) pelo custo médio do material naquele momento; material sem custo aparece como "sem custo" e não soma em R$.
- **Estorno:** só do apontamento cujas peças a etapa seguinte ainda não usou e com a OS aberta; devolve peças e consumo e usa o R$ gravado no original; o alerta de negativo segue a regra acima.

## Decidido pelo cliente

- Consumo apontado no kanban; sobras e perdas no encerramento.
- Tela: indicador no topo + aba Consumo (A+B), com Economia, Excesso e Economia líquida.
- Excesso aparece; estorno existe.
- Sem saldo livre: aceita, estoque negativo, alerta.

## Escolhas minhas (corrigíveis)

- R$ pelo custo médio do material, como a simulação.
- Material da lista do produto tem consumo apontado no encerramento.
- Previsto acompanha o produzido até o encerramento.
- Alerta de estoque negativo no painel e no Estoque, sem e-mail.

## Fica para quem constrói

- Nome e forma do evento de alerta e onde ele aparece no painel.
- Migração do `consumption` único dos apontamentos antigos para a lista (leitura dos dois formatos, como no item 1).
