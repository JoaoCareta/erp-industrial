-- Economia (09/12/2026): a baixa guarda de onde saiu, para a devolução desfazer exatamente o que ela tirou: from_reserve da
-- reserva que restava da OS e from_free do saldo livre que entrou na reserva; o resto da baixa passou do livre. A baixa
-- anterior fica nula e conta como saída inteira da reserva, a única forma aceita antes da V13.
-- Só afrouxa: a versão anterior da API continua válida (ADR 0011, M5).
alter table stock_movement
  add column from_reserve decimal(18,6) null,
  add column from_free decimal(18,6) null;
