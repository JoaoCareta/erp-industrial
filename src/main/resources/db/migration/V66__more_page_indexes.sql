-- P5.1 (segunda parte): índices das listas paginadas de peças, correções e terceiros, na ordem das consultas.
create index piece_movement_page on piece_movement(plant_id, created_at, id);
create index piece_movement_part_page on piece_movement(plant_id, part_id, created_at, id);
create index kit_correction_page on kit_correction(plant_id, created_at, id);
create index kit_correction_state_page on kit_correction(plant_id, state, created_at, id);
create index external_shipment_page on external_shipment(plant_id, shipped, lot_number);


-- Busca de lotes de terceiros por OS e peça sem ler as tabelas da produção: o envio grava o número da OS e o nome
-- da peça (ou do produto, no lote por kit). Os lotes existentes recebem os dois agora; a OS não muda depois da criação.
alter table external_shipment add column order_number bigint, add column lot_name varchar(500);
-- Duas atualizações: um if() misturaria a collation da coluna com a do json_value().
update external_shipment s join production_order o on o.plant_id=s.plant_id and o.id=s.order_id
set s.order_number=o.number, s.lot_name=o.product_name where s.contract_unit='kit';
update external_shipment s join production_order o on o.plant_id=s.plant_id and o.id=s.order_id
set s.order_number=o.number, s.lot_name=json_value(o.pieces,concat('$[',s.piece_index,'].name'))
where s.contract_unit<>'kit';
