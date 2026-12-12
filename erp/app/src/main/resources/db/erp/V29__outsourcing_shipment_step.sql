-- Dia na fábrica (R1-07, decisão de 11/12/2026): o terceiro faz uma etapa da peça. A remessa por peça grava a etapa (o índice
-- no roteiro congelado na OS); as peças mandadas saem do disponível dela e as devolvidas contam como concluídas nela.
-- Nula nos lotes de kit e nos lotes antigos por peça, que não mexem no roteiro da OS.
-- Só acrescenta: a versão anterior da API continua no ar sem conhecer a coluna (ADR 0011, M5).
alter table external_shipment add column step_index int null check (step_index >= 0);
