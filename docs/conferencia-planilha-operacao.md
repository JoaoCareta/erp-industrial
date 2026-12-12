# Conferência da planilha com o painel operacional

A OS de 150 kits da planilha exige **2.250 peças em 12 cartões**. O ERP reproduz as quantidades por peça e por material. A liberação com os saldos originais encontra uma diferença de cadastro que precisa de decisão do Estoque. Na ficha, a chapa verde é UF. No inventário, é DF.

A edição conferida de `ERP_Fabrica_Master_Menus_Completos.xlsx` tem SHA-256 `87d597c4057601240932a5390a90fbf0e70bd97986ab2649a8f207d0ade8127d`. Os endereços abaixo usam o número da aba no arquivo. A coluna de valores do ensaio vem do oráculo conferido no Excel. Os testes criam identificadores e nomes de cadastro sintéticos. [Células e cenários de referência](../erp/app/src/test/resources/workbook-oracle.json) · [Testes das APIs operacionais](../erp/app/src/test/kotlin/erp/WorkbookOperationsTest.kt)

## Necessidade da OS e disponibilidade do estoque

A quantidade da OS está em `4!D5`. As bases de consumo da variante desmontada estão em `3!B9:G9` e `3!S9:T9`. A comparação usa a publicação dessa variante. O roteiro e os cartões correspondem às linhas 55–66 da aba 2 e 7–18 da aba 5.

| Material | Por kit | Necessidade de 150 kits | Físico na origem | Livre após a liberação no ensaio |
|---|---:|---:|---:|---:|
| Placa branca | 0,2 | 30 em `4!G5` | 500 em `9!B14` | 470 |
| Placa vermelha | 0,13333 | 19,9995 em `4!I5` | 500 em `9!B13` | 480,0005 |
| Placa verde UF | 0,0164 | 2,46 em `4!K5` | Sem linha correspondente em Estoque MP | 0 após entrada de ensaio de 2,46 UF |
| Caixa | 1 | 150 em `4!X5` | 1.000 em `9!B10` | 850 |

Com os cadastros originais, o ERP recusa a liberação e mantém em zero a reserva da OS. O teste prossegue ao registrar uma entrada **simulada** de 2,46 unidades no UUID da chapa UF. As 500 unidades da chapa DF de `9!A15:B15` continuam livres. Estoque e Engenharia precisam identificar o material correto para homologar essa OS com dados da fábrica. O valor de `4!K5` é comparado nas seis casas da quantidade industrial.

Na planilha, `4!G5` calcula a necessidade total quando a OS passa a “Em Andamento” ou “Concluida”. A baixa em `9!D14` procura o nome da matéria-prima nos cabeçalhos da aba 4. Quando a busca falha, soma a quantidade de **Madeira 4** em `4!L:M`. Por esse caminho, a saída gravada em `9!D14` é zero embora a necessidade da placa branca esteja em `4!G5`. No ERP, a liberação reserva o material por UUID. O consumo semanal aparece com a baixa efetivamente apontada. [Decisões de Produção e Estoque](plano-paridade-industrial.md)

## Cartões disponíveis por etapa

`5!D7:F18` contém três cartões de 300 peças e nove de 150. Os doze estão em “Fila” na coluna G. Aplicando a primeira etapa de cada roteiro de `2!I55:K66`, o painel apresenta **11 cartões e 2.100 peças em Corte Laser**, **1 cartão e 150 peças em Checklist** e zero peças concluídas. O teste confere as doze quantidades pelos índices das peças da OS.

O controle `1!A17` busca a palavra “Pendente” e retorna zero. As células `1!C17` e `1!F17` contam um cartão em Pintura e dois concluídos de outra OS. As quantidades desses três cartões estão vazias em `5!E4:F6`. Esses estados permitem conferir a contagem de cartões da planilha. A quantidade de peças concluídas dessa outra OS exige a identificação da ficha e dos multiplicadores pelo PCP.

## Capacidade e separação

Para o produto identificado em `13!G6`, a aba 13 exige **2, 1, 1, 1 e 2 peças** nas linhas 5–9. No arquivo original, as cinco disponibilidades são zero. O detalhe do ERP reproduz os cinco quocientes e a capacidade zero de `13!H6` e `1!B22`.

No cenário recalculado `completedParts`, cinco cartões da OS de 150 passam a “Concluido” em `5!G7`, `G9`, `G11`, `G13` e `G17`. O Excel apura **300, 150, 150, 150 e 300 peças** em `13!D5:D9`. Cada componente permite 150 kits. O gargalo em `13!H6` e o painel em `1!B22` chegam a **150 kits**.

O teste aponta cada uma das três etapas das cinco peças pela API e confere esses valores no detalhe e no painel. A capacidade da variante que exige os doze componentes continua zero porque faltam sete. Ao separar um kit da ficha de cinco componentes, o ERP preserva o físico e passa a indicar **149 kits livres**. A fórmula de `13!D5` continua contando as peças historicamente concluídas. A diferença de uma unidade confirma o efeito da separação aprovado para Produção e Estoque. [Regra e responsáveis](plano-regras-e-paineis-industriais.md)

## Compra e alerta de reposição

Em `7!C4:D4`, a compra de 500 unidades por R$ 2.500 gera 500 unidades físicas e custo médio de R$ 5. O ERP reproduz o físico em `9!E4`, o custo em `9!H4` e o consumo zero em `9!F4`. O painel indica zero alertas para esse material.

Em `9!E5:G5`, físico zero e consumo zero geram “REPOR” pela comparação `físico <= consumo`. A fórmula semanal da coluna F inicia o período no domingo. O painel operacional usa **livre < consumo real das últimas 168 horas**. Nesse exemplo, o material tem saldo suficiente. Sem limite digitado, a simulação por datas segue a mesma regra e também dá saldo suficiente (terceiro dia, T2-02); com o consumo do período digitado como limite, a base física reproduz o resultado “Repor” da planilha. Estoque e Compras conferem a regra operacional na decisão de 28/11. [Aprovação da janela e da base de reposição](plano-paridade-industrial.md#decisões-e-exemplos-de-aceite-de-28112026)

No resultado gravado da aba 1, as buscas das linhas 7, 10, 11 e 12 devolvem `#N/A` nas colunas E:G. Essas 12 células exigem conciliação dos cadastros para fornecer saldos. A lista do ERP identifica os materiais pelo cadastro da fábrica e distingue saldo zero, ausência de acesso e falha de leitura.
