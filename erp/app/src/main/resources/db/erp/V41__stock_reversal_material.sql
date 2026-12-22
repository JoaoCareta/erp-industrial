-- A visão publicada do estorno passa a dizer o material: com ele, quem procura o estorno de um movimento usa a chave
-- (plant_id, material_id, source_id) em vez de ler o extrato da fábrica. A coluna nova não muda quem já lê a visão.
create or replace view stock_reversal as
select plant_id,source_id,request_id,occurred_at,material_id from stock_movement where source_id is not null;
