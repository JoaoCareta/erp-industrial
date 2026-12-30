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

## Como repetir

Num ramo de prova, ponha `ERP_YEAR_VOLUME: measure` no `env` do passo que roda `scripts/verify.ps1 -Stage Integration`, no job `integration` do `verify.yml`. A tabela sai na saída de `aYearOfOrdersIsMeasured`, em `TEST-erp.ReadsStayFlatTest.xml`, no artefato `backend-evidence`. Sem a variável, o teste é pulado. Use só banco descartável.
