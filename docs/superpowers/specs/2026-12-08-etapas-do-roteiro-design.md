# Etapas do roteiro: exclusão, setor, parâmetros e roteiro do produto

Data: 08/12/2026. Item 1 de 4 do ajuste de etapas pedido pelo cliente (os outros: consumo real e economia da produção; retalhos; subproduto vira produto filho).

## Por quê

O cliente monta o roteiro na ficha da Engenharia e esbarra em quatro limites:

1. Não consegue excluir uma etapa digitada errada: desmarcar a tira do roteiro, mas o nome continua na lista de escolhas (`RouteEditor.tsx`, "desmarcar uma etapa antiga não a tira da lista").
2. Só o corte tem parâmetros (espessura, peças por placa, minutos por corte), fixos em `PieceLine`. As outras etapas não têm como dizer quanto tempo levam por parâmetro nem que material gastam.
3. Um setor só "é dono" de uma etapa com o mesmo nome dele (`StageSectors.resolve` casa nome da etapa com nome/id do setor). Uma etapa "Furação" feita pela Usinagem fica sem setor: só quem vê a fábrica inteira a enxerga e aponta.
4. O roteiro é só por peça. Limpeza e Embalagem são do produto montado, não de uma peça, e hoje não têm onde entrar.

Os parâmetros entram em conta de custo e consumo; o operador continua apontando concluídas e perdidas (consumo real e sobra ficam para o item 2).

## Objetivos

- Excluir uma etapa do roteiro em edição, inclusive a digitada errada, sem resto na tela.
- Cada etapa tem um setor responsável escolhido numa lista; um setor pode ter várias etapas.
- Cada etapa tem os parâmetros que quem monta a ficha escolher, de três tipos:
  - **Tempo**: minutos por kit; soma no tempo da etapa e vira custo pelo R$/hora da etapa.
  - **Material da etapa**: material do estoque e quantidade por kit; entra no consumo previsto e na reserva da OS e no custo de material.
  - **Informativo**: nome e valor em texto (ex.: "Temperatura do forno: 200 °C"); só aparece para o operador.
- A ficha tem, além do roteiro de cada peça, um **roteiro do produto** com etapas no mesmo formato, executadas depois que as peças completam o kit.
- O operador vê no kanban os parâmetros da etapa que vai apontar.

## Fora do escopo (itens seguintes)

- Consumo real no apontamento, sobra de material voltando ao estoque, "Economia da produção" (item 2).
- Peças ou kits a mais que o lote (item 2; hoje continua barrado).
- Retalhos (item 3) e a troca de "subproduto" por "produto filho" (item 4).
- Cadastro de etapas reutilizáveis e "copiar etapas de outra ficha".

## Anti-objetivos (falha mesmo que funcione)

- Uma OS já liberada mudar de roteiro, parâmetros ou setor porque a ficha mudou.
- Ficha publicada mudar de custo sem nova versão.
- Perder o R$/hora já gravado das etapas existentes ou os apontamentos já feitos.
- Etapa antiga sumir do kanban da equipe que hoje a vê.

## Restrições do projeto

- Ficha e OS guardam as peças em JSON; a etapa hoje é texto dentro de `steps`. A OS copia as peças na liberação.
- A visão `V2__erp_baseline_views.sql` (linha ~39) lê o nome da etapa direto do JSON da OS por `piece_index`/`step_index`.
- `stage_report.piece_index` e `step_index` são `NOT NULL` com `>= 0`.
- O R$/hora (`StageRates`) e a simulação de custos usam o nome da etapa como chave.
- Kotlin sem `!!`; regras de módulo (`-api`, `ModuleGraphTest`); dinheiro com 2 casas; testes de aceite sem `@Autowired` em parâmetro.

## Abordagens consideradas

- **A. Etapa vira registro dentro da ficha (escolhida).** Nome, setor, parâmetros no JSON da ficha, versionados com ela; o roteiro do produto é uma segunda lista no mesmo formato; a OS copia tudo na liberação. Reaproveita versionamento, cópia na OS e kanban, e deixa quem monta a ficha escolher os parâmetros por etapa. Custo: a mesma etapa é remontada em cada ficha.
- **B. Cadastro de etapas.** Etapa cadastrada uma vez com setor e parâmetros padrão; a ficha referencia e preenche valores. Reaproveita e protege o R$/hora contra renomeação, mas exige cadastro novo com regras de alteração e contraria a escolha por fase. Descartada.
- **C. Roteiro do produto como "peça fantasma".** Reaproveita a máquina das peças, mas a peça falsa aparece em custo, consumo e apontamentos. Descartada.

O cliente escolheu A.

## Desenho

### Formato da etapa (Engenharia)

`steps: List<String>` vira lista de etapas com:

- `name` — regras de hoje (até `Limits.STEP_NAME`, texto limpo, sem repetir no mesmo roteiro).
- `sectorId` — setor da fábrica marcado como etapa de produção (`PlantSector.productionStep`). Obrigatório em etapa nova.
- `parameters` — lista com `kind` (`TIME`, `MATERIAL`, `INFO`), `name` e o valor do tipo:
  - `TIME`: minutos por kit, positivo, até `SheetLimits.MINUTES`, 6 casas.
  - `MATERIAL`: `materialId`, `unitId` e quantidade por kit (mesmas regras de `MaterialLine`); material ativo.
  - `INFO`: valor em texto limpo, até 80 caracteres.

Os campos de corte de `PieceLine` (espessura, peças por placa, minutos por corte) ficam como estão, com a mesma conta; o tempo calculado do corte continua indo para a etapa de corte.

**Tempo da etapa** = soma dos parâmetros `TIME` (+ tempo calculado do corte, se for a etapa de corte). O `stageMinutes` de hoje vira um parâmetro `TIME` chamado "Tempo da etapa" quando a ficha antiga é lida.

**Materiais da ficha** = materiais do produto (lista de hoje) + materiais das etapas. O mesmo material pode aparecer em várias etapas e também na lista do produto; o consumo previsto, a reserva da OS e o custo de material somam as quantidades por material (a unidade é a de referência do material). Dentro de uma mesma etapa o material não se repete. O cartão do operador mostra só a parte da etapa dele. `Sheet.references()` e `Composition.requireAcyclic` passam a incluir os materiais das etapas.

### Roteiro do produto

`Sheet` ganha `productSteps` (mesmo formato de etapa, de 0 a `SheetLimits.STEPS`). Material e tempo das etapas do produto são por kit.

Na OS: a primeira etapa do produto recebe os kits que as peças completaram (`RoutingProgress.finished` de hoje). O saldo segue a mesma regra das peças, com `perKit = 1`. Com roteiro do produto, a OS termina (e o kit entra no estoque de acabados) pelo concluído na última etapa do produto; sem ele, como hoje.

Kanban: as colunas das etapas do produto vêm depois das colunas das peças; o cartão mostra o nome do produto no lugar da peça. Uma etapa do produto com o mesmo nome de uma etapa de peça tem coluna própria (a coluna é roteiro + nome). Nas peças a coluna continua sendo o nome; a mesma etapa com setores diferentes em peças diferentes cai na mesma coluna, e cada cartão segue o setor da sua etapa para visibilidade e apontamento. Com roteiro do produto, a coluna final reúne só os kits concluídos na última etapa do produto; as peças que fecharam o kit aparecem como kits na primeira etapa do produto, nunca contadas duas vezes.

### Setor

Visibilidade, apontamento e campos protegidos passam a usar o `sectorId` gravado na etapa (copiado na OS). Etapa antiga, sem `sectorId`, resolve o setor pelo nome como hoje (`StageSectors.resolve`), então ninguém perde o que já vê. No editor, etapa antiga sem setor resolvido aparece marcada "escolha o setor" e a ficha não publica sem ele.

### Compatibilidade de dados

Sem migração de dados: a leitura aceita etapa em texto (formato antigo) e em registro (novo); toda gravação escreve o formato novo. Isso vale para ficha, rascunho e OS. A visão V2 passa a ler o nome tanto do texto quanto do registro.

### Tela da ficha (Engenharia)

- O roteiro vira uma lista de cartões, um por etapa, na ordem (arrastar e setas como hoje). Cada cartão: nome, setor (lista), parâmetros (incluir/remover, tipo, nome, valor; material com a mesma busca de material da ficha) e botão **Excluir etapa**.
- "Incluir etapa" continua oferecendo etapas padrão, setores e nome digitado. Nome digitado e excluído não fica na tela.
- A mesma lista aparece em "Roteiro do produto", abaixo das peças.
- Os campos de corte continuam no cartão da etapa de corte.

### Kanban e apontamento

O cartão de apontamento mostra os parâmetros da etapa: informativos, tempo e material previsto para a quantidade do cartão. Quem não tem o campo de custos não vê valores em R$ (regra atual). O apontamento em si não muda (concluídas e perdidas).

### Custos

O tempo por etapa vem da soma acima; o R$/hora continua pelo nome da etapa. O custo de material soma os materiais das etapas.

## Decidido pelo cliente

- Abordagem A.
- Três tipos de parâmetro; quem monta a ficha escolhe quais entram em cada etapa.
- Setor escolhido numa lista; etapas antigas pegam o setor pelo nome.
- Tempo soma no tempo da etapa; material da etapa soma no consumo da ficha.
- O mesmo material pode aparecer em mais de uma etapa; as quantidades se somam.

## Escolhas minhas (corrigíveis)

- Tempo e material dos parâmetros são **por kit**, como o tempo e os materiais da ficha hoje.
- Sem migração de dados: leitura dos dois formatos.
- Colunas do kanban: roteiro + nome; coluna final só com kits concluídos quando há roteiro do produto.
- Informativo com até 80 caracteres; sem limite novo de parâmetros além de `SheetLimits.STEPS` por roteiro e 20 parâmetros por etapa.

## Fica para quem constrói

- Como o apontamento identifica uma etapa do produto (`piece_index`/`step_index` são `NOT NULL >= 0`): coluna nova, índice reservado ou tabela própria.
- Nome dos tipos e campos no contrato (`openapi.json`) e na tela, seguindo o glossário.
- Atualizar `docs/comportamento/*` e o glossário com as telas e regras novas.
