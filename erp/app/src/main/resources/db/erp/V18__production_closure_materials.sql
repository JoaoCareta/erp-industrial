-- Economia (09/12/2026): o encerramento confere a perda de cada material da OS antes de devolver a reserva restante. Cada
-- perda é uma linha só-inserção com previsto zero, real igual à perda e o custo médio do material naquele momento; a baixa
-- no estoque usa o id da OS como chave do apontamento (um encerramento por OS).
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create table production_closure_material (
  plant_id varchar(255) not null,
  order_id uuid not null,
  material_id uuid not null,
  planned decimal(18,6) not null,
  actual decimal(18,6) not null,
  unit_cost decimal(30,12) null,
  primary key (plant_id, order_id, material_id),
  constraint fk_production_closure_material_order foreign key (plant_id, order_id)
    references production_order (plant_id, id),
  constraint ck_production_closure_material_amounts check (planned >= 0 and actual >= 0 and (unit_cost is null or unit_cost >= 0))
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger production_closure_material_append_only_delete before delete on production_closure_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger production_closure_material_append_only_update before update on production_closure_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
