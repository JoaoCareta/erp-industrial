-- P5.1: índices das listas paginadas por cursor, na mesma ordem das consultas.
create index stock_movement_page on stock_movement(plant_id, material_id, sequence_id);
create index product_sale_page on product_sale(plant_id, sale_date, created_at, request_id);
create index material_purchase_page on material_purchase(plant_id, purchase_date, created_at, id);
create index production_order_page on production_order(plant_id, number);
