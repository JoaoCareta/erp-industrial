-- Composição, 1.2 (07/12/2026): o custo do inventário inicial digitado no Estoque (stock_account.opening_cost) vira o preço
-- digitado em Compras (material_price, V6). Cada preço entra com um set_at fixo, meio-dia UTC de 31/12/1999: em qualquer fuso
-- da fábrica ainda é 31/12/1999, véspera da primeira data de compra aceita (BusinessDate.FIRST, 01/01/2000). Assim a compra
-- continua vencendo, como até aqui, inclusive a lançada depois desta migração com data passada; na tela, "digitado em
-- 31/12/1999". Correção de dados idempotente (ADR 0011, M6): o material que já tem preço não é copiado de novo. A coluna
-- opening_cost deixa de ser lida e só sai num release seguinte, com ADR (M5).
-- Contagem esperada: select count(*) from stock_account where opening_cost is not null (linhas novas em material_price).
insert into material_price (plant_id, material_id, unit_price, set_at, actor_subject, actor_issuer)
select a.plant_id, a.material_id, a.opening_cost, '1999-12-31 12:00:00', 'V7__purchasing_copy_opening_cost', 'flyway'
from stock_account a
where a.opening_cost is not null
    and not exists (select 1 from material_price m where m.plant_id = a.plant_id and m.material_id = a.material_id);
