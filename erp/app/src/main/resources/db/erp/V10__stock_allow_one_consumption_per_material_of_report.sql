-- Composição, 7.2 (08/12/2026): a baixa automática de um apontamento lança um movimento de consumo por material (a OS de
-- subproduto baixa placa crua e tinta no mesmo apontamento). A chave herdada da baseline (stock_report_movement: um movimento
-- por apontamento) passa a valer por material, em ix_stock_movement_report_material; a repetição da mesma baixa continua
-- barrada. Só afrouxa: a versão anterior da API, com um movimento por apontamento, continua válida (ADR 0011, M5).
alter table stock_movement
  add unique key ix_stock_movement_report_material (plant_id, order_id, report_id, material_id),
  drop key stock_report_movement;
