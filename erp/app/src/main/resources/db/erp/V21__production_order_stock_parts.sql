-- Peças do estoque recebidas pela OS (plano do estoque de peças, Decisões 3, 4, 8 e 9): uma entrada por movimento do Estoque
-- que as reservou, com a peça, a etapa em que entram no roteiro, a quantidade e o custo da reserva. Vazia nas OS de antes.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
alter table production_order add column stock_parts longtext character set utf8mb4 collate utf8mb4_bin null
    check (json_valid(stock_parts));
