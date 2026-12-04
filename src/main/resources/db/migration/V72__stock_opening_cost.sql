-- Custo unitário do inventário inicial: preço do material na simulação de custos enquanto ele não tiver compra.
alter table stock_account add column opening_cost decimal(15,2) null check(opening_cost >= 0);
