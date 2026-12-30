# Leituras com o volume de um ano, 30/12/2026

Quanto cada tela lê do banco depois de um ano de fábrica, antes e depois de a OS encerrada deixar de pesar nas leituras. O [ReadsStayFlatTest](../../erp/app/src/test/kotlin/erp/ReadsStayFlatTest.kt) confere a cada mudança, com poucas OS, se a leitura cresce; esta medida é feita à mão e mostra o tamanho.

- **Volume:** 2.000 OS encerradas, 150 mil apontamentos e 200 mil baixas de material, espalhados em cerca de 11 meses, e 3 OS abertas. Dados gerados pelo teste.
- **Máquina:** runner `ubuntu-24.04` do GitHub Actions, MariaDB 11.8 (antes: run 52678256010; depois: run 52702754481).
- **Linhas lidas:** soma dos contadores `Handler_read_*` e `Handler_icp_attempts` da sessão durante uma leitura. **Tempo:** mediana de 5 leituras.

| Leitura | Linhas, antes | Linhas, depois | ms, antes | ms, depois |
|---|---:|---:|---:|---:|
| Peças do estoque | 739.998 | 2.692 | 487 | 14 |
| Detalhe de uma peça | 734.570 | 3.267 | 496 | 20 |
| Materiais | 619.507 | 302 | 139 | 5 |
| Painel: etapas | 21.334 | 552 | 12 | 7 |
| Painel: montagem | 707.461 | 443 | 485 | 10 |
| Painel: quinzena | 1.526.373 | 28.403 | 706 | 49 |
| Painel: terceiros | 2.618 | 365 | 6 | 7 |
| Painel: alertas de estoque | 619.588 | 381 | 114 | 5 |
| Kanban | 21.177 | 395 | 12 | 7 |
| Resumo de Terceiros | 12.448 | 206 | 8 | 3 |

O que sobra na quinzena é a própria janela: o consumo e as conferências dos últimos 15 dias, que não crescem com a história.

## Movimentos do período no Painel

Medida de antes e depois da `V11` ([ADR 0053](../adr/0053-movimentos-do-periodo-pela-data.md)), no mesmo volume, com 2.000 vendas expedidas, 2.000 abatimentos e 4.000 compras a mais, metade delas estornada (antes: run 52764789123; depois: run 52768138960). O período de 30 dias tem cerca de 15 mil movimentos.

| Leitura | Linhas, antes | Linhas, depois | ms, antes | ms, depois |
|---|---:|---:|---:|---:|
| Movimentos do dia | 235.623 | 6.635 | 74 | 24 |
| Movimentos de 30 dias | 520.018 | 292.290 | 469 | 485 |
| Gestão: vendas do dia | 695 | 695 | 9 | 11 |
| Gestão: terceiros do dia | 694 | 694 | 8 | 11 |
| Gestão: vendas de 30 dias | 2.869 | 2.869 | 15 | 24 |

As duas execuções são de máquinas diferentes: as linhas se comparam à risca, e os tempos, com folga. A consulta da Gestão não mudou e serve de régua para o tempo. No período de 30 dias, as linhas caem e o tempo fica igual: quase todo ele é montar e mandar cada movimento.

## Como repetir

Num ramo de prova, ponha `ERP_YEAR_VOLUME: measure` no `env` do passo que roda `scripts/verify.ps1 -Stage Integration`, no job `integration` do `verify.yml`. A tabela sai na saída de `aYearOfOrdersIsMeasured`, em `TEST-erp.ReadsStayFlatTest.xml`, no artefato `backend-evidence`. Sem a variável, o teste é pulado. Use só banco descartável.
