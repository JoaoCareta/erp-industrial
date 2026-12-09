-- Economia (09/12/2026): o apontamento grava, por material, o previsto da baixa automática, o consumo real da lista do operador
-- e o custo médio do material naquele momento. As colunas material_id/consumed de production_stage_report ficam e passam a ir
-- nulas no apontamento novo. O apontamento anterior vira linhas com previsto = real = o que a baixa dele tirou do estoque
-- (stock_movement, kind = 'consumption'): sem economia nem excesso retroativos; o apontamento sem baixa não ganha linha.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create table production_report_material (
  plant_id varchar(255) not null,
  order_id uuid not null,
  request_id uuid not null,
  material_id uuid not null,
  planned decimal(18,6) not null,
  actual decimal(18,6) not null,
  unit_cost decimal(30,12) null,
  primary key (plant_id, order_id, request_id, material_id),
  constraint fk_production_report_material_report foreign key (plant_id, order_id, request_id)
    references production_stage_report (plant_id, order_id, request_id),
  constraint ck_production_report_material_amounts check (planned >= 0 and actual >= 0 and (unit_cost is null or unit_cost >= 0))
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

insert into production_report_material(plant_id, order_id, request_id, material_id, planned, actual, unit_cost)
select m.plant_id, m.order_id, m.report_id, m.material_id, -sum(m.quantity), -sum(m.quantity), null
  from stock_movement m
  join production_stage_report r on r.plant_id = m.plant_id and r.order_id = m.order_id and r.request_id = m.report_id
  where m.kind = 'consumption'
  group by m.plant_id, m.order_id, m.report_id, m.material_id;

create trigger production_report_material_append_only_delete before delete on production_report_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger production_report_material_append_only_update before update on production_report_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
